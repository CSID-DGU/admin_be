package DGU_AI_LAB.admin_be.domain.users.service;

import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.repository.*;
import DGU_AI_LAB.admin_be.domain.users.entity.*;
import DGU_AI_LAB.admin_be.domain.users.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** Real DB commit failure after remote success. No runtime services or passwords are used. */
@DataJpaTest
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class PasswordCompensationCommitTest {
    @Autowired UserRepository users;
    @Autowired PasswordResetRequestRepository resets;
    @Autowired ChangeRequestRepository changes;
    @Autowired RequestRepository requests;
    @Autowired PlatformTransactionManager manager;
    @Autowired JdbcTemplate jdbc;

    @Test
    void finalDatabaseFailurePreservesOldPasswordAndRetryDoesNotRedispatch() {
        var tx = new TransactionTemplate(manager);
        var ids = tx.execute(s -> {
            var u = User.builder().email("commit-test@example.invalid").password("oldweb")
                    .name("test").studentId("01234").phone("010").department("CS").ubuntuUsername("commituser").build();
            u.changeUbuntuPasswordHash("$6$old$hash");
            u.assignUbuntuAccount("LAB", 31111L, 31111L);
            users.saveAndFlush(u);
            var c = changes.saveAndFlush(ChangeRequest.password(u));
            var r = resets.saveAndFlush(PasswordResetRequest.pending(c, u,
                    new PasswordHashes("newweb-password-longer-than-limit", "$6$new$hash")));
            return new Long[]{u.getUserId(), c.getChangeRequestId(), r.getPasswordResetRequestId()};
        });
        var jobs = mock(JobClient.class);
        var tokens = mock(TokenService.class);
        var login = mock(UserLoginService.class);
        var notices = mock(PasswordResetNotifier.class);
        var service = new PasswordResetService(users, requests, resets, changes, jobs, tokens, login, notices, manager);
        when(jobs.registerPasswordChange(eq("LAB"), any())).thenReturn(77L);
        service.approve(ids[1], ids[0], "test");
        Long operation = tx.execute(s -> resets.findById(ids[2]).orElseThrow().getTargets().get("LAB").getOperationId());
        when(jobs.getResult("LAB", "password-tx", operation)).thenReturn(
                new JobResultResponseDTO(operation.toString(), "password-tx", 77L, "SUCCESS", null, null, null));
        // Force an actual SQL commit/flush failure, not an in-memory mock rollback.
        jdbc.execute("ALTER TABLE users ALTER COLUMN password VARCHAR(10)");
        try {
            assertThatThrownBy(() -> service.advance(ids[1])).isInstanceOf(RuntimeException.class);
            tx.execute(s -> {
                assertThat(users.findById(ids[0]).orElseThrow().getPassword()).isEqualTo("oldweb");
                var r = resets.findById(ids[2]).orElseThrow();
                assertThat(r.getStatus()).isEqualTo(Status.PROCESSING);
                assertThat(r.getTargets().get("LAB").succeeded()).isTrue();
                return null;
            });
            verifyNoInteractions(tokens, notices);
        } finally {
            jdbc.execute("ALTER TABLE users ALTER COLUMN password VARCHAR(255)");
        }
        service.advance(ids[1]);
        Status finalStatus = tx.execute(s -> resets.findById(ids[2]).orElseThrow().getStatus());
        assertThat(finalStatus).isEqualTo(Status.FULFILLED);
        verify(jobs, times(1)).registerPasswordChange(eq("LAB"), any());
        verify(tokens, times(1)).logout(ids[0]);
        verify(notices, times(1)).applied(any());
    }
}
