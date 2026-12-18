package DGU_AI_LAB.admin_be.domain.users.entity;

import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 비밀번호 변경 요청(변경 요청 종류 PASSWORD)을 컨테이너에 반영하는 데 필요한 값. 새 비밀번호를 정하는 것은
 * 사용자(또는 대신 정해 주는 관리자)지만, 컨테이너까지 바꾸는 일은 관리자 승인을 거쳐 config-server 작업으로만 한다.
 *
 * <p>상태·검토자·검토 시각은 변경 요청({@link ChangeRequest})에만 있다. 여기서는 그 상태를 바꾸면서 함께 움직여야
 * 하는 값(해시, 작업 번호)을 같이 다룬다.
 *
 * <pre>
 * PENDING ──승인──▶ PROCESSING ──작업 성공──▶ FULFILLED
 *    │  ▲               │
 *    │  └──전체 보상 복구 확인──┘
 *    ├──승인(리눅스 계정 없음)──▶ FULFILLED
 *    └──거절──▶ DENIED
 * </pre>
 *
 * <p>새 비밀번호는 웹 로그인용(BCrypt)·리눅스 계정용(SHA-512 crypt) 해시로만 들고, 적용되거나 거절되면 비운다.
 */
@Entity
@Getter
@Table(name = "password_reset_requests")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PasswordResetRequest extends BaseTimeEntity {

    /** 재설정 신청의 ID. 신규 원격 작업은 targets의 시도 ID를 사용한다. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "password_reset_request_id")
    private Long passwordResetRequestId;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "change_request_id", nullable = false, unique = true)
    private ChangeRequest changeRequest;

    /** 비밀번호가 바뀌는 계정. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "ubuntu_password_hash")
    private String ubuntuPasswordHash;

    /** 구버전 단일 FARM 작업 번호. V31 이관 이후 신규 작업 번호는 targets에 기록한다. */
    @Column(name = "job_id")
    private Long jobId;

    @Column(length = 24, nullable = false)
    private String executionPhase = "READY";
    /** 기존 DB SSH 해시. 실행기는 이 값과의 일치 여부를 검사하며 로그/API에는 노출하지 않는다. */
    @Column(length = 255)
    private String rollbackHash;

    @jakarta.persistence.ElementCollection(fetch = FetchType.EAGER)
    @jakarta.persistence.CollectionTable(name = "password_reset_targets",
            joinColumns = @JoinColumn(name = "password_reset_request_id"))
    @jakarta.persistence.MapKeyColumn(name = "server_name", length = 16)
    private java.util.Map<String, PasswordResetTarget> targets = new java.util.TreeMap<>();

    public void prepareTargets() {
        if ("ROLLED_BACK".equals(executionPhase)) targets.clear();
        if (targets.isEmpty()) {
            user.getUbuntuAccounts().stream().filter(UbuntuAccount::isActive)
                    .forEach(a -> targets.put(a.getServerName(), new PasswordResetTarget(a.getUsername())));
        } else {
            targets.values().forEach(PasswordResetTarget::retry);
        }
        if (!targets.isEmpty()) {
            rollbackHash = user.getUbuntuPasswordHash();
            if (rollbackHash == null || !rollbackHash.startsWith("$6$")) {
                throw new BusinessException("기존 SSH 비밀번호를 확인할 수 없어 변경을 시작하지 않습니다.", ErrorCode.INVALID_REQUEST_STATUS);
            }
        }
        executionPhase = "APPLYING";
    }

    public boolean hasAttemptedTargets() { return !targets.isEmpty() && !"ROLLED_BACK".equals(executionPhase); }

    public void beginRollback() {
        if (targets.values().stream().anyMatch(t -> !t.terminal())) throw new IllegalStateException("진행 중인 변경과 롤백은 겹칠 수 없습니다.");
        executionPhase = "ROLLING_BACK";
        targets.values().forEach(PasswordResetTarget::prepareRollback);
    }
    public void recoveryRequired() { executionPhase = "RECOVERY_REQUIRED"; }
    public boolean rollingBack() { return targets.values().stream().anyMatch(t -> t.getRollbackState() != null); }
    public void rolledBack() {
        if (!targets.values().stream().allMatch(t -> "SUCCESS".equals(t.getRollbackState()))) throw new IllegalStateException("미확인 롤백");
        executionPhase = "ROLLED_BACK";
        rollbackHash = null;
        changeRequest.returnToPending();
    }

    private void requireNoAttemptedTargets() {
        if (hasAttemptedTargets()) throw new BusinessException(
                "서버 반영 또는 복구 중인 비밀번호는 변경하거나 거절할 수 없습니다. 전체 복구가 확인될 때까지 재승인할 수 없습니다.",
                ErrorCode.PASSWORD_RESET_IN_PROGRESS);
    }

    private PasswordResetRequest(ChangeRequest changeRequest, User user, PasswordHashes hashes) {
        this.changeRequest = changeRequest;
        this.user = user;
        this.passwordHash = hashes.web();
        this.ubuntuPasswordHash = hashes.ubuntu();
    }

    public static PasswordResetRequest pending(ChangeRequest changeRequest, User user, PasswordHashes hashes) {
        return new PasswordResetRequest(changeRequest, user, hashes);
    }

    public Status getStatus() {
        return changeRequest.getStatus();
    }

    /** 승인 전이면 새 비밀번호를 다시 정할 수 있다. 사용자가 신청을 다시 낸 경우다. */
    public void replacePassword(PasswordHashes hashes) {
        ensurePending();
        requireNoAttemptedTargets();
        this.passwordHash = hashes.web();
        this.ubuntuPasswordHash = hashes.ubuntu();
    }

    public void startProcessing(User admin, String adminComment, Long jobId) {
        ensurePending();
        changeRequest.startProcessing(admin, adminComment);
        this.jobId = jobId;
    }

    /** 리눅스 계정이 없어 컨테이너에 반영할 것이 없을 때, 승인과 함께 바로 적용한다. */
    public void applyWithoutJob(User admin, String adminComment) {
        ensurePending();
        changeRequest.approve(admin, adminComment);
        clearPassword();
        executionPhase = "COMPLETED";
    }

    public void completeJob() {
        requireProcessing();
        changeRequest.completeProcessing();
        clearPassword();
        executionPhase = "COMPLETED";
    }

    /** 작업이 실패했다. 다시 승인하거나 거절할 수 있게 승인 전으로 되돌린다. */
    public void returnToPending() {
        requireProcessing();
        changeRequest.returnToPending();
        this.jobId = null;
    }

    public void deny(User admin, String adminComment) {
        ensurePending();
        requireNoAttemptedTargets();
        changeRequest.deny(admin, adminComment);
        clearPassword();
    }

    /** 신청자가 비활성화·탈퇴돼 검토 없이 닫는다. */
    public void closeWithoutReview() {
        ensurePending();
        requireNoAttemptedTargets();
        changeRequest.closeWithoutReview();
        clearPassword();
    }

    public PasswordHashes hashes() {
        return new PasswordHashes(passwordHash, ubuntuPasswordHash);
    }

    private void clearPassword() {
        this.passwordHash = null;
        this.ubuntuPasswordHash = null;
        this.rollbackHash = null;
    }

    /** 승인 전인지 확인한다. 반영 중이면 PASSWORD_RESET_IN_PROGRESS, 끝난 신청이면 PASSWORD_RESET_ALREADY_CLOSED. */
    public void ensurePending() {
        if (getStatus() == Status.PROCESSING) {
            throw new BusinessException(ErrorCode.PASSWORD_RESET_IN_PROGRESS);
        }
        if (getStatus() != Status.PENDING) {
            throw new BusinessException(ErrorCode.PASSWORD_RESET_ALREADY_CLOSED);
        }
    }

    private void requireProcessing() {
        if (getStatus() != Status.PROCESSING) {
            throw new BusinessException("적용 중인 재설정 신청이 아닙니다.", ErrorCode.INVALID_REQUEST_STATUS);
        }
    }
}
