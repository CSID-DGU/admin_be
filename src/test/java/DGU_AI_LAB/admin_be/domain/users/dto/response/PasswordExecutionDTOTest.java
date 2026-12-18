package DGU_AI_LAB.admin_be.domain.users.dto.response;

import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.users.entity.PasswordHashes;
import DGU_AI_LAB.admin_be.domain.users.entity.PasswordResetRequest;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordExecutionDTOTest {
    @Test
    void onlyExposesStageAndJobIdentityNotPasswordMaterial() throws Exception {
        var user = User.builder().email("fixture@example.invalid").password("old-web-fixture")
                .name("fixture").ubuntuUsername("fixture-user").build();
        user.changeUbuntuPasswordHash("$6$old$fixture");
        user.assignUbuntuAccount(21000L, 21000L);
        var reset = PasswordResetRequest.pending(ChangeRequest.password(user), user,
                new PasswordHashes("new-web-fixture", "$6$new$fixture"));
        reset.prepareTargets();
        var target = reset.getTargets().get("FARM");
        target.claim();
        target.registered(123L);
        target.fail();
        reset.beginRollback();
        target.claimRollback();
        target.registeredRollback(124L);
        reset.recoveryRequired();

        var mapper = new ObjectMapper().findAndRegisterModules();
        var json = mapper.writeValueAsString(PasswordExecutionDTO.from(reset));
        assertThat(json).contains("RECOVERY_REQUIRED", "FARM", "123", "124");
        assertThat(json).doesNotContain("$6$", "web-fixture", "rollbackHash", "passwordHash", "fixture-user");
        assertThat(mapper.readTree(json).get("targets").get(0).size()).isEqualTo(9);
    }
}
