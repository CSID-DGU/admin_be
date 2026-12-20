package DGU_AI_LAB.admin_be.domain.users.dto.response;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Schema(description = "내 정보 응답 DTO")
public record MyInfoResponseDTO(
        @Schema(description = "사용자 고유 ID", example = "1")
        Long userId,
        @Schema(description = "이메일 주소", example = "yukyum6@gmail.com")
        String email,
        @Schema(description = "자주 사용하는 이메일 — 없으면 학교 이메일과 같다는 뜻", example = "user@gmail.com")
        String contactEmail,
        @Schema(description = "학번", example = "202312345")
        String studentId,
        @Schema(description = "이름", example = "이수아")
        String name,
        @Schema(description = "전화번호", example = "010-1234-5678")
        String phone,
        @Schema(description = "학과", example = "컴퓨터공학과")
        String department,
        @Schema(description = "가입 시 정한 Ubuntu 계정명 — 이 계정의 모든 컨테이너가 이 이름을 쓴다", example = "hongildong")
        String ubuntuUsername,
        @Schema(description = "Ubuntu 비밀번호가 정해져 있는지 — false면 다음 신청에서 비밀번호를 받는다", example = "true")
        boolean hasUbuntuPassword,
        @Schema(description = "계정 활성화 여부", example = "true")
        Boolean isActive,
        @Schema(description = "사용자 권한", example = "USER", allowableValues = {"USER", "LAB_ADMIN", "ADMIN"})
        Role role,
        @Schema(description = "졸업 예정일 — null이면 아직 입력하지 않은 사용자(화면이 입력을 받는다)", example = "2027-02-26")
        LocalDate expectedGraduationDate,
        @Schema(description = "계정 생성 일시", example = "2026-01-09T15:25:28")
        LocalDateTime createdAt,
        @Schema(description = "계정 수정 일시", example = "2026-01-09T15:25:28")
        LocalDateTime updatedAt
) {
    public static MyInfoResponseDTO fromEntity(User u) {
        return new MyInfoResponseDTO(
                u.getUserId(),
                u.getEmail(),
                u.getContactEmail(),
                u.getStudentId(),
                u.getName(),
                u.getPhone(),
                u.getDepartment(),
                u.getUbuntuUsername(),
                u.hasUbuntuPassword(),
                u.getIsActive(),
                u.getRole(),
                u.getExpectedGraduationDate(),
                u.getCreatedAt(),
                u.getUpdatedAt()
        );
    }
}
