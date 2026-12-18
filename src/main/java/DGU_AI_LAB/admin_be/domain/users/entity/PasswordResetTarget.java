package DGU_AI_LAB.admin_be.domain.users.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

/** 클러스터별 비밀번호 적용 상태. 원격 호출 전에 시도 ID를 커밋해 재시작 후에도 같은 작업만 조회한다. */
@Embeddable
@Getter
@NoArgsConstructor
public class PasswordResetTarget {
    @Column(nullable = false, length = 100)
    private String username;
    @Column(nullable = false, length = 16)
    private String state;
    private Long operationId;
    private Long jobId;
    private LocalDateTime startedAt;
    @Column(length = 24)
    private String rollbackState;
    private Long rollbackOperationId;
    private Long rollbackJobId;
    private LocalDateTime rollbackStartedAt;

    public PasswordResetTarget(String username) {
        this.username = username;
        this.state = "READY";
    }

    public void claim() {
        if (!"READY".equals(state)) throw new IllegalStateException("이미 등록 중인 대상입니다.");
        operationId = java.util.UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
        if (operationId == 0) operationId = 1L;
        jobId = null;
        startedAt = LocalDateTime.now();
        state = "WAITING";
    }
    public void registered(Long jobId) { this.jobId = jobId; }
    public void success() { state = "SUCCESS"; }
    public void fail() { state = "FAILED"; }
    /** Registration was definitively rejected before any remote execution. */
    public void unchanged() { state = "UNCHANGED"; }
    public boolean terminal() { return succeeded() || "FAILED".equals(state) || "UNCHANGED".equals(state); }
    public void prepareRollback() { rollbackState = "UNCHANGED".equals(state) ? "SUCCESS" : "READY"; }
    public void claimRollback() {
        if (!"READY".equals(rollbackState)) throw new IllegalStateException("롤백 등록 중복");
        rollbackOperationId = java.util.UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
        if (rollbackOperationId == 0) rollbackOperationId = 1L;
        rollbackStartedAt = LocalDateTime.now();
        rollbackState = "WAITING";
    }
    public void registeredRollback(Long id) { rollbackJobId = id; }
    public void rollbackSucceeded() { rollbackState = "SUCCESS"; }
    public void rollbackFailed() { rollbackState = "RECOVERY_REQUIRED"; }
    public void retry() { if ("FAILED".equals(state)) state = "READY"; }
    public boolean waiting() { return "WAITING".equals(state); }
    public boolean succeeded() { return "SUCCESS".equals(state); }
}
