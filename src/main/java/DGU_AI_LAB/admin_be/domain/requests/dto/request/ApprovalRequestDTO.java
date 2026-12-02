package DGU_AI_LAB.admin_be.domain.requests.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 승인 본문. 대상 신청은 경로의 번호로 정한다. */
public record ApprovalRequestDTO(
        @NotNull(message = "이미지 ID는 필수로 입력해야 합니다.")
        Long imageId,
        @NotNull(message = "리소스 그룹 ID는 필수로 입력해야 합니다.")
        Integer resourceGroupId,
        // requests.admin_comment가 300자다.
        @Size(max = 300, message = "승인 코멘트는 300자 이하여야 합니다.")
        String adminComment,
        @NotNull(message = "지도교수 승인 확인은 필수로 입력해야 합니다.")
        @AssertTrue(message = "지도교수 승인을 확인한 뒤에만 승인할 수 있습니다.")
        Boolean professorApprovalConfirmed,
        @Schema(description = "관리자가 확인한 기존 홈과 Unix 계정. 기존 홈이 없거나 번호가 다르면 생성을 거부합니다.")
        @Valid ExistingHome existingHome
) {
    public ApprovalRequestDTO(Long imageId, Integer resourceGroupId, String adminComment, Boolean professorApprovalConfirmed) {
        this(imageId, resourceGroupId, adminComment, professorApprovalConfirmed, null);
    }

    public record ExistingHome(
            @NotNull @Positive Long expectedUid,
            @NotNull @Positive Long expectedGid,
            @NotBlank @Pattern(regexp = "[a-z_][a-z0-9_-]{0,31}") String primaryGroupName
    ) {}
}
