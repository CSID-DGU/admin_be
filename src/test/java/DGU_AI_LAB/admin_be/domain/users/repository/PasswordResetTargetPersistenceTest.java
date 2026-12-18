package DGU_AI_LAB.admin_be.domain.users.repository;

import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.users.entity.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
@ActiveProfiles("test")
class PasswordResetTargetPersistenceTest {
    @Autowired TestEntityManager em;

    @Test
    void retainsIndependentAttemptsAfterReloadAndRetry() {
        var user = em.persist(User.builder().email("target-test@example.invalid").password("encoded")
                .name("test").studentId("12345").phone("010").department("CS").ubuntuUsername("testuser").build());
        user.changeUbuntuPasswordHash("$6$old$hash");
        user.assignUbuntuAccount("FARM", 21001L, 21001L);
        user.assignUbuntuAccount("LAB", 31001L, 31001L);
        var change = em.persist(ChangeRequest.password(user));
        var reset = em.persist(PasswordResetRequest.pending(change, user, new PasswordHashes("web", "linux")));
        reset.prepareTargets();
        reset.getTargets().values().forEach(PasswordResetTarget::claim);
        var farm = reset.getTargets().get("FARM");
        farm.registered(77L);
        farm.success();
        reset.getTargets().get("LAB").fail();
        var operation = farm.getOperationId();
        var id = reset.getPasswordResetRequestId();
        em.flush();
        em.clear();
        var restored = em.find(PasswordResetRequest.class, id);
        assertThat(restored.getTargets()).containsOnlyKeys("FARM", "LAB");
        restored.beginRollback();
        restored.getTargets().get("FARM").claimRollback();
        restored.getTargets().get("FARM").registeredRollback(177L);
        restored.recoveryRequired();
        em.flush();
        em.clear();
        restored = em.find(PasswordResetRequest.class, id);
        assertThat(restored.getTargets().get("FARM").getOperationId()).isEqualTo(operation);
        assertThat(restored.getTargets().get("FARM").getJobId()).isEqualTo(77L);
        assertThat(restored.getTargets().get("FARM").succeeded()).isTrue();
        assertThat(restored.getTargets().get("LAB").getState()).isEqualTo("FAILED");
        assertThat(restored.getTargets().get("FARM").getRollbackState()).isEqualTo("WAITING");
        assertThat(restored.getTargets().get("FARM").getRollbackJobId()).isEqualTo(177L);
        assertThat(restored.getTargets().get("FARM").getRollbackOperationId()).isNotEqualTo(operation);
        assertThat(restored.getExecutionPhase()).isEqualTo("RECOVERY_REQUIRED");
        assertThat(restored.getRollbackHash()).isEqualTo("$6$old$hash");
    }
}
