package DGU_AI_LAB.admin_be.domain.users.dto.response;

import DGU_AI_LAB.admin_be.domain.users.entity.PasswordResetRequest;
import java.time.LocalDateTime;
import java.util.List;

/** 관리자 상태 조회용. 비밀번호·해시·원격 오류 본문을 포함하지 않는다. */
public record PasswordExecutionDTO(String phase, List<Target> targets) {
    public record Target(String cluster, String applyState, Long operationId, Long jobId,
                         LocalDateTime startedAt, String rollbackState, Long rollbackOperationId,
                         Long rollbackJobId, LocalDateTime rollbackStartedAt) {}

    public static PasswordExecutionDTO from(PasswordResetRequest reset) {
        return new PasswordExecutionDTO(reset.getExecutionPhase(), reset.getTargets().entrySet().stream()
                .map(e -> new Target(e.getKey(), e.getValue().getState(), e.getValue().getOperationId(),
                        e.getValue().getJobId(), e.getValue().getStartedAt(), e.getValue().getRollbackState(),
                        e.getValue().getRollbackOperationId(), e.getValue().getRollbackJobId(),
                        e.getValue().getRollbackStartedAt())).toList());
    }
}
