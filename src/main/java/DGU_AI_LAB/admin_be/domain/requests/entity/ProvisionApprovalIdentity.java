package DGU_AI_LAB.admin_be.domain.requests.entity;

import DGU_AI_LAB.admin_be.domain.requests.dto.request.UserCreationRequestDTO.SupplementaryGroup;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** Config가 저장하는 기존 홈 승인 입력. 비밀번호나 해시는 저장하지 않는다. */
public record ProvisionApprovalIdentity(
        String username,
        @JsonProperty("expected_uid") Long expectedUid,
        @JsonProperty("expected_gid") Long expectedGid,
        @JsonProperty("primary_group_name") String primaryGroupName,
        String gecos,
        @JsonProperty("home_must_exist") boolean homeMustExist,
        @JsonProperty("account_must_exist") boolean accountMustExist,
        @JsonProperty("account_supplementary_groups") List<SupplementaryGroup> accountGroups,
        @JsonProperty("supplementary_groups") List<SupplementaryGroup> groups
) {
    public ProvisionApprovalIdentity {
        primaryGroupName = primaryGroupName == null ? username : primaryGroupName;
        gecos = Objects.requireNonNullElse(gecos, "");
        accountGroups = sorted(accountGroups);
        groups = sorted(groups);
    }

    private static List<SupplementaryGroup> sorted(List<SupplementaryGroup> groups) {
        if (groups == null) return List.of();
        return groups.stream().distinct().sorted(Comparator.comparing(SupplementaryGroup::name)
                .thenComparing(SupplementaryGroup::gid, Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
    }
}
