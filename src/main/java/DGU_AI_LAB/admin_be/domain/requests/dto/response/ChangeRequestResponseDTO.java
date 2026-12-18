package DGU_AI_LAB.admin_be.domain.requests.dto.response;

import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeType;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.time.LocalDateTime;

@Schema(description = "변경 요청 응답 DTO")
@Builder
public record ChangeRequestResponseDTO(
        @Schema(description = "변경 요청 고유 ID", example = "1")
        Long changeRequestId,
        @Schema(description = "원본 서버 신청 ID. 계정 단위 변경(PASSWORD)이면 null", example = "42", nullable = true)
        Long originalRequestId,
        @Schema(description = "변경 타입", example = "EXPIRES_AT", allowableValues = {"EXPIRES_AT", "GROUP", "RESOURCE_GROUP", "CONTAINER_IMAGE", "PORT", "PASSWORD"})
        ChangeType changeType,
        @Schema(description = "변경 전 값 (JSON)", example = "20")
        @JsonRawValue String oldValue,
        @Schema(description = "변경 후 값 (JSON). PASSWORD면 null", example = "50", nullable = true)
        @JsonRawValue String newValue,
        @Schema(description = "변경 요청 사유. PASSWORD면 null", example = "프로젝트 요구사항 변경으로 인한 용량 증설", nullable = true)
        String reason,
        @Schema(description = "처리 상태", example = "PENDING", allowableValues = {"PENDING", "PROCESSING", "FULFILLED", "DENIED"})
        Status status,
        @Schema(description = "관리자 코멘트", example = "변경 요청을 승인합니다.", nullable = true)
        String adminComment,
        @Schema(description = "변경 요청자 정보")
        AdminUserInfo requestedBy,
        @Schema(description = "변경 요청 생성 일시", example = "2026-03-02T15:36:29")
        LocalDateTime createdAt,
        DGU_AI_LAB.admin_be.domain.users.dto.response.PasswordExecutionDTO passwordExecution
) {
    public static ChangeRequestResponseDTO fromEntity(ChangeRequest changeRequest) {
        return fromEntity(changeRequest, null);
    }

    public static ChangeRequestResponseDTO fromEntity(ChangeRequest changeRequest,
            DGU_AI_LAB.admin_be.domain.users.dto.response.PasswordExecutionDTO execution) {
        return ChangeRequestResponseDTO.builder()
                .changeRequestId(changeRequest.getChangeRequestId())
                .originalRequestId(changeRequest.getRequest() == null ? null : changeRequest.getRequest().getRequestId())
                .changeType(changeRequest.getChangeType())
                .oldValue(changeRequest.getOldValue())
                .newValue(changeRequest.getNewValue())
                .reason(changeRequest.getReason())
                .status(changeRequest.getStatus())
                .adminComment(changeRequest.getAdminComment())
                .requestedBy(AdminUserInfo.fromEntity(changeRequest.getRequestedBy()))
                .createdAt(changeRequest.getCreatedAt())
                .passwordExecution(execution)
                .build();
    }

    @Schema(description = "변경 요청자 정보")
    @Builder
    public record AdminUserInfo(
            @Schema(description = "사용자 고유 ID", example = "1")
            Long userId,
            @Schema(description = "이메일 주소", example = "yukyum6@gmail.com")
            String email,
            @Schema(description = "이름", example = "이수아")
            String name
    ) {
        public static AdminUserInfo fromEntity(User user) {
            return AdminUserInfo.builder()
                    .userId(user.getUserId())
                    .email(user.getEmail())
                    .name(user.getName())
                    .build();
        }
    }
}
