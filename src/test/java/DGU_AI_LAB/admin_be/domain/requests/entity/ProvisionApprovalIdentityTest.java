package DGU_AI_LAB.admin_be.domain.requests.entity;

import DGU_AI_LAB.admin_be.domain.requests.dto.request.UserCreationRequestDTO.SupplementaryGroup;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProvisionApprovalIdentityTest {
    @Test
    void terminalProofRequiresMatchingRequestOwnerGenerationGroupsAndResultIds() {
        var group = new SupplementaryGroup("team", 70541L);
        var other = new SupplementaryGroup("another", null);
        var approved = new ProvisionApprovalIdentity("legacy", 10104L, 10103L, "legacyg", "", true, false,
                List.of(group, other, group), null);
        var canonical = new ProvisionApprovalIdentity("legacy", 10104L, 10103L, "legacyg", null, true, false,
                List.of(other, group), List.of());
        assertThat(approved).isEqualTo(canonical);
        var made = new JobResultResponseDTO.Result(10104L, 10103L, "pod", "node", List.of());
        var result = new JobResultResponseDTO("42", "provision", 44L, "SUCCESS", null, null, made,
                "legacy", canonical, 41L, null);
        assertThat(result.matchesApproval(42L, "legacy", approved, 41L)).isTrue();
        assertThat(result.matchesApproval(43L, "legacy", approved, 41L)).isFalse();
        assertThat(result.matchesApproval(42L, "other", approved, 41L)).isFalse();
        assertThat(result.matchesApproval(42L, "legacy", approved, null)).isFalse();
        assertThat(result.matchesApproval(42L, "legacy", null, 41L)).isFalse();
        var wrongIds = new JobResultResponseDTO.Result(10104L, 10104L, "pod", "node", List.of());
        for (var incomplete : java.util.Arrays.asList(null, wrongIds)) {
            var invalid = new JobResultResponseDTO("42", "provision", 44L, "SUCCESS", null, null, incomplete,
                    "legacy", canonical, 41L, null);
            assertThat(invalid.matchesApproval(42L, "legacy", approved, 41L)).isFalse();
        }
    }
}
