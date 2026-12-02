package DGU_AI_LAB.admin_be.domain.requests.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "관리자용 요청 승인 요청 DTO")
public record ApproveRequestDTO(

        @Schema(description = "승인할 요청 ID", example = "1")
        @NotNull(message = "요청 ID는 필수로 입력해야 합니다.")
        Long requestId,

        @Schema(description = "적용할 컨테이너 이미지 ID", example = "1")
        @NotNull(message = "이미지 ID는 필수로 입력해야 합니다.")
        Long imageId,

        @Schema(description = "할당할 리소스 그룹 ID", example = "1")
        @NotNull(message = "리소스 그룹 ID는 필수로 입력해야 합니다.")
        Integer resourceGroupId,

        // requests.admin_comment가 300자다.
        @Schema(description = "관리자 승인 코멘트 (선택 사항)", example = "사용 목적에 따라 리소스를 할당함")
        @Size(max = 300, message = "승인 코멘트는 300자 이하여야 합니다.")
        String adminComment,

        // 지도교수 승인을 확인하고 승인한 관리자. 비어 있으면 지도교수 승인 확인을 기록하지 않는다(테스트 Pod 자동 승인).
        Long professorApprovedByAdminId,
        ApprovalRequestDTO.ExistingHome existingHome
) {
    public ApproveRequestDTO(Long requestId, Long imageId, Integer resourceGroupId, String adminComment, Long professorApprovedByAdminId) {
        this(requestId, imageId, resourceGroupId, adminComment, professorApprovedByAdminId, null);
    }

    public ApproveRequestDTO(Long requestId, Long imageId, Integer resourceGroupId, String adminComment) {
        this(requestId, imageId, resourceGroupId, adminComment, null);
    }
}
