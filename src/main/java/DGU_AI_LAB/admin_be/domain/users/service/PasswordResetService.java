package DGU_AI_LAB.admin_be.domain.users.service;

import DGU_AI_LAB.admin_be.domain.alarm.dto.ChangeRequestDecision;
import DGU_AI_LAB.admin_be.domain.alarm.dto.ChangeRequestNotice;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.PasswordChangeRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.requests.job.JobResults;
import DGU_AI_LAB.admin_be.domain.requests.repository.ChangeRequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.users.dto.response.PasswordResetSummaryDTO;
import DGU_AI_LAB.admin_be.domain.users.entity.PasswordHashes;
import DGU_AI_LAB.admin_be.domain.users.entity.PasswordResetRequest;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.PasswordResetRequestRepository;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.error.exception.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 비밀번호 변경 요청(변경 요청 종류 PASSWORD)의 상태를 바꾼다: 신청 → 관리자 승인 → config-server 작업 → 결과 반영
 * (상태 전이는 {@link PasswordResetRequest}). 신청은 변경 요청 번호로 가리킨다.
 *
 * <p>웹 비밀번호가 곧 SSH(Ubuntu) 비밀번호라, 컨테이너에 반영된 것을 확인한 뒤에야 DB의 두 해시를 바꾼다.
 * 반영은 작업으로 등록하고, 결과 조회와 보상 복구는 {@link #advance}에서 이어간다.
 *
 * <p>사용자 행 잠금으로 트랜잭션을 시작한다. 컨테이너 승인도 같은 행을 잠그고 SSH 해시를 읽으므로, 한 사용자에게
 * 비밀번호 교체 작업과 컨테이너 생성 작업이 함께 돌지 않는다 — 겹치면 새 컨테이너만 옛 비밀번호로 만들어진다.
 * 잠금이 트랜잭션의 첫 읽기여야 그 뒤의 확인이 잠금을 얻은 시점의 상태를 본다(먼저 읽으면 그때의 스냅샷으로 본다).
 *
 * <p>신청 행만 바꾸는 거절·되돌리기도 사용자 행부터 잠근다. 신청 행을 고치면 DB가 외래 키 확인으로 사용자 행을
 * 잠그므로, 신청 행부터 잠그면 승인(사용자 → 신청)과 잠금 순서가 반대가 돼 동시에 눌렀을 때 교착으로 500이 난다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final List<Status> OPEN = List.of(Status.PENDING, Status.PROCESSING);

    private final UserRepository userRepository;
    private final RequestRepository requestRepository;
    private final PasswordResetRequestRepository resetRepository;
    private final ChangeRequestRepository changeRequestRepository;
    private final JobClient jobClient;
    private final TokenService tokenService;
    private final UserLoginService userLoginService;
    private final PasswordResetNotifier notifier;
    private final PlatformTransactionManager transactionManager;

    /** 접수 알림의 "바뀌는 내용". 새 비밀번호는 해시로만 있어 적을 값이 없다. */
    private static final String CHANGE_DESCRIPTION = "새 비밀번호로 변경";

    /** @param notice 새로 만든 신청의 접수 알림 값. 승인을 기다리던 신청의 새 비밀번호만 바꿨으면 null */
    public record Submission(PasswordResetSummaryDTO request, ChangeRequestNotice notice) {
        public boolean created() {
            return notice != null;
        }
    }

    /** @param decision 이 자리에서 끝났으면(적용·거절) 그 결과 알림 값. 반영 작업만 등록했으면 null */
    private record Outcome(PasswordResetSummaryDTO request, ChangeRequestDecision decision) {}

    /**
     * 재설정 신청을 낸다. 아무것도 바꾸지 않고 승인 대기로 둔다. 사용자당 열린 신청은 하나라, 승인 전에 다시 내면
     * 그 신청의 새 비밀번호만 바뀐다.
     *
     * @throws BusinessException 앞선 신청을 컨테이너에 반영하는 중이면(409, PASSWORD_RESET_IN_PROGRESS)
     */
    public Submission submit(Long userId, PasswordHashes hashes) {
        return inTransaction(() -> {
            User user = lockUser(userId);
            requireActive(user);
            Optional<PasswordResetRequest> open =
                    resetRepository.findAllByUserIdAndStatusIn(userId, OPEN).stream().findFirst();
            if (open.isPresent()) {
                open.get().replacePassword(hashes);
                return new Submission(PasswordResetSummaryDTO.fromEntity(open.get()), null);
            }
            ChangeRequest changeRequest = changeRequestRepository.save(ChangeRequest.password(user));
            PasswordResetRequest reset = resetRepository.save(PasswordResetRequest.pending(changeRequest, user, hashes));
            log.info("[passwordReset] changeRequestId={} userId={} 비밀번호 변경 요청 접수", changeRequest.getChangeRequestId(), userId);
            return new Submission(PasswordResetSummaryDTO.fromEntity(reset),
                    ChangeRequestNotice.of(changeRequest, CHANGE_DESCRIPTION));
        });
    }

    /**
     * 신청을 승인한다. 리눅스 계정이 있으면 컨테이너에 반영하는 작업을 등록하고 PROCESSING으로 둔 채 돌아온다.
     * 계정이 없으면(첫 승인 전, 또는 회수 뒤) 바꿀 컨테이너가 없으므로 바로 적용한다 — 다음 승인이 이 해시로 계정을 만든다.
     *
     * <p>대상·기존 해시·시도 번호를 먼저 커밋한 뒤 클러스터별로 전송한다. 확정 실패 시 모든 대상의
     * 기존 비밀번호 복구를 확인해야 승인 대기로 돌아간다. 결과 불명은 새 작업을 보내지 않고 조회한다.
     */
    public PasswordResetSummaryDTO approve(Long changeRequestId, Long adminId, String adminComment) {
        Long userId = userIdOf(changeRequestId);
        Outcome approval = inTransaction(() -> {
            User user = lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            reset.ensurePending();
            requireActive(user);
            // 생성 작업은 승인 때 읽은 해시로 계정을 만든다. 그 사이 바꾸면 DB만 새 해시가 되고 새 컨테이너는
            // 옛 비밀번호로 남는다. 승인도 이 사용자 행을 잠그고 해시를 읽으므로 이 확인과 겹치지 않는다.
            if (requestRepository.existsByUser_UserIdAndStatus(userId, Status.PROCESSING)
                    || requestRepository.existsByUser_UserIdAndStatus(userId, Status.MIGRATING)) {
                throw new BusinessException(ErrorCode.UBUNTU_PASSWORD_CHANGE_WHILE_PROVISIONING);
            }
            User admin = userRepository.getReferenceById(adminId);
            if (user.isReleasingUbuntuAccount()) {
                throw new BusinessException(ErrorCode.UBUNTU_ACCOUNT_RELEASING);
            }
            reset.prepareTargets();
            if (reset.getTargets().isEmpty()) {
                apply(user, reset.hashes());
                reset.applyWithoutJob(admin, adminComment);
                return new Outcome(PasswordResetSummaryDTO.fromEntity(reset), ChangeRequestDecision.of(reset.getChangeRequest()));
            }
            // 이 커밋 이후에만 원격 작업을 등록한다. 두 번째 클러스터 실패로 첫 작업 기록을 잃지 않는다.
            reset.startProcessing(admin, adminComment, null);
            return new Outcome(PasswordResetSummaryDTO.fromEntity(reset), null);
        });
        log.info("[passwordReset] changeRequestId={} 승인: adminId={}, status={}", changeRequestId, adminId, approval.request().status());
        if (approval.decision() != null) {
            afterApplied(approval.decision(), userId);
        }
        if (approval.decision() == null) advance(changeRequestId);
        return approval.request();
    }

    public PasswordResetSummaryDTO deny(Long changeRequestId, Long adminId, String adminComment) {
        Long userId = userIdOf(changeRequestId);
        Outcome denied = inTransaction(() -> {
            lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            reset.deny(userRepository.getReferenceById(adminId), adminComment);
            return new Outcome(PasswordResetSummaryDTO.fromEntity(reset), ChangeRequestDecision.of(reset.getChangeRequest()));
        });
        log.info("[passwordReset] changeRequestId={} 거절: adminId={}", changeRequestId, adminId);
        notifier.denied(denied.decision());
        return denied.request();
    }

    /** 컨테이너 반영 작업이 성공했다. 두 해시를 바꾸고 기존 로그인을 끊는다. 이미 반영된 신청이면 아무것도 하지 않는다. */
    public void complete(Long changeRequestId) {
        Long userId = userIdOf(changeRequestId);
        ChangeRequestDecision applied = inTransaction(() -> {
            User user = lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            if (reset.getStatus() != Status.PROCESSING) {
                return null;
            }
            if (reset.rollingBack() || !reset.getTargets().isEmpty() && !reset.getTargets().values().stream().allMatch(t -> t.succeeded())) {
                return null;
            }
            apply(user, reset.hashes());
            reset.completeJob();
            return ChangeRequestDecision.of(reset.getChangeRequest());
        });
        if (applied == null) {
            return;
        }
        log.info("[passwordReset] changeRequestId={} 적용 완료(SSH 포함)", changeRequestId);
        afterApplied(applied, userId);
    }

    /**
     * 컨테이너 반영 작업이 성공하지 못했다. 다시 승인하거나 거절할 수 있게 승인 대기로 되돌린다.
     *
     * @return 되돌린 신청. 이미 다른 상태면 빈 값
     */
    public Optional<PasswordResetSummaryDTO> returnToPending(Long changeRequestId) {
        Long userId = userIdOf(changeRequestId);
        return inTransaction(() -> {
            lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            if (reset.getStatus() != Status.PROCESSING) {
                return Optional.empty();
            }
            // 신규 요청은 전체 보상 롤백이 확인된 rolledBack()만 승인 대기로 전환한다.
            if (!reset.getTargets().isEmpty()) {
                return Optional.empty();
            }
            reset.returnToPending();
            if (!reset.getUser().getIsActive() && !reset.hasAttemptedTargets()) {
                // 반영하는 사이 비활성화된 사용자다. 다시 승인할 수 없으므로 승인 대기로 남기지 않는다.
                reset.closeWithoutReview();
            }
            return Optional.of(PasswordResetSummaryDTO.fromEntity(reset));
        });
    }

    /**
     * 비활성화·탈퇴된 사용자의 승인 대기 신청을 닫는다. 남겨 두면 관리자 목록에 계속 보이고, 승인하면 쓸 수 없는
     * 계정의 비밀번호가 바뀐다. 반영 중인 신청은 작업 결과가 나올 때 정리된다({@link #returnToPending}).
     */
    public void closePendingOf(Long userId) {
        int closed = inTransaction(() -> {
            lockUser(userId);
            List<PasswordResetRequest> pending =
                    resetRepository.findAllByUserIdAndStatusForShare(userId, Status.PENDING);
            var closable = pending.stream().filter(r -> !r.hasAttemptedTargets()).toList();
            closable.forEach(PasswordResetRequest::closeWithoutReview);
            return closable.size();
        });
        if (closed > 0) {
            log.info("[passwordReset] userId={} 비활성화로 승인 대기 신청 {}건을 닫음", userId, closed);
        }
    }

    private static final String PASSWORD_TRANSACTION = "password-tx";
    private record Dispatch(String cluster, Long operationId, String username, String hash, String expected, boolean rollback) {
        @Override public String toString() { return "PasswordDispatch[cluster=" + cluster + ", operationId=" + operationId + ", rollback=" + rollback + "]"; }
    }
    private record Waiting(String cluster, Long operationId, Long jobId, java.time.LocalDateTime startedAt, boolean rollback) {}

    /** All dispatch intent is committed before sending. Unknown delivery is queried, never blindly reissued. */
    public void advance(Long changeRequestId) {
        Long userId = userIdOf(changeRequestId);
        List<Dispatch> dispatches = inTransaction(() -> {
            lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            if (reset.getStatus() != Status.PROCESSING) return List.of();
            List<Dispatch> out = new java.util.ArrayList<>();
            boolean rollback = reset.rollingBack();
            reset.getTargets().forEach((cluster, target) -> {
                if (rollback && "READY".equals(target.getRollbackState())) {
                    target.claimRollback();
                    out.add(new Dispatch(cluster, target.getRollbackOperationId(), target.getUsername(),
                            reset.getRollbackHash(), reset.getUbuntuPasswordHash(), true));
                } else if (!rollback && "READY".equals(target.getState())) {
                    target.claim();
                    out.add(new Dispatch(cluster, target.getOperationId(), target.getUsername(),
                            reset.getUbuntuPasswordHash(), reset.getRollbackHash(), false));
                }
            });
            return out;
        });
        for (Dispatch d : dispatches) {
            Long jobId;
            try {
                jobId = jobClient.registerPasswordChange(d.cluster(),
                        new PasswordChangeRegisterRequestDTO(d.operationId(), d.username(), d.hash(), d.expected()));
            } catch (Exception e) {
                boolean rejected = e instanceof DGU_AI_LAB.admin_be.domain.requests.job.PasswordRegistrationRejectedException
                        || JobResults.neverReachedServer(e);
                updateTarget(changeRequestId, userId, d.cluster(), d.operationId(), d.rollback(), t -> {
                    if (rejected) {
                        if (d.rollback()) t.rollbackFailed(); else t.unchanged();
                    }
                }, !rejected || d.rollback());
                continue;
            }
            updateTarget(changeRequestId, userId, d.cluster(), d.operationId(), d.rollback(), t -> {
                if (d.rollback()) t.registeredRollback(jobId); else t.registered(jobId);
            }, false);
        }
        List<Waiting> waiting = inTransaction(() -> {
            lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            if (reset.getStatus() != Status.PROCESSING) return List.of();
            List<Waiting> out = new java.util.ArrayList<>();
            reset.getTargets().forEach((cluster, t) -> {
                if (reset.rollingBack()) {
                    if ("WAITING".equals(t.getRollbackState())) out.add(new Waiting(cluster,
                            t.getRollbackOperationId(), t.getRollbackJobId(), t.getRollbackStartedAt(), true));
                } else if (t.waiting()) out.add(new Waiting(cluster, t.getOperationId(), t.getJobId(), t.getStartedAt(), false));
            });
            return out;
        });
        for (Waiting w : waiting) {
            try {
                if (JobResults.awaitingRegistration(w.jobId(), w.startedAt())) continue;
                var result = jobClient.getResult(w.cluster(), PASSWORD_TRANSACTION, w.operationId());
                if (result == null || !PASSWORD_TRANSACTION.equals(result.kind())
                        || !String.valueOf(w.operationId()).equals(result.requestId())
                        || result.jobId() == null || JobResults.isFromOtherJob(w.jobId(), result)
                        || (!JobResults.PHASE_SUCCESS.equals(result.phase()) && !JobResults.PHASE_FAIL.equals(result.phase()))) {
                    if ((result != null && JobResults.PHASE_UNKNOWN.equals(result.phase()))
                            || (w.startedAt() != null && w.startedAt().isBefore(java.time.LocalDateTime.now().minusMinutes(30)))) {
                        updateTarget(changeRequestId, userId, w.cluster(), w.operationId(), w.rollback(), t -> {}, true);
                    }
                    continue;
                }
                updateTarget(changeRequestId, userId, w.cluster(), w.operationId(), w.rollback(), t -> {
                    if (w.rollback()) {
                        if ("SUCCESS".equals(result.phase())) t.rollbackSucceeded(); else t.rollbackFailed();
                    } else {
                        if ("SUCCESS".equals(result.phase())) t.success(); else t.fail();
                    }
                }, w.rollback() && !"SUCCESS".equals(result.phase()));
            } catch (Exception e) {
                updateTarget(changeRequestId, userId, w.cluster(), w.operationId(), w.rollback(), t -> {}, true);
            }
        }
        boolean complete = inTransaction(() -> {
            lockUser(userId);
            PasswordResetRequest reset = lockReset(changeRequestId);
            if (reset.getStatus() != Status.PROCESSING || reset.getTargets().isEmpty()) return false;
            if (reset.rollingBack()) {
                if (reset.getTargets().values().stream().allMatch(t -> "SUCCESS".equals(t.getRollbackState()))) reset.rolledBack();
                return false;
            }
            if (reset.getTargets().values().stream().anyMatch(t -> !t.terminal())) return false;
            if (reset.getTargets().values().stream().allMatch(t -> t.succeeded())) return true;
            reset.beginRollback();
            return false;
        });
        // No new stage/retry/failure Slack messages. Recovery status is exposed by the admin API.
        if (complete) complete(changeRequestId);
    }

    private void updateTarget(Long changeId, Long userId, String cluster, Long operationId, boolean rollback,
            java.util.function.Consumer<DGU_AI_LAB.admin_be.domain.users.entity.PasswordResetTarget> update, boolean recovery) {
        inTransaction(() -> {
            lockUser(userId);
            PasswordResetRequest reset = lockReset(changeId);
            var target = reset.getTargets().get(cluster);
            if (reset.getStatus() == Status.PROCESSING && target != null
                    && (rollback ? "WAITING".equals(target.getRollbackState()) : target.waiting())
                    && java.util.Objects.equals(operationId, rollback ? target.getRollbackOperationId() : target.getOperationId())) {
                update.accept(target);
                if (recovery) reset.recoveryRequired();
            }
            return null;
        });
    }

    public void requireSettledForAccountMutation(Long userId) {
        for (Status state : OPEN) {
            if (resetRepository.findAllByUserIdAndStatusForShare(userId, state).stream()
                    .anyMatch(r -> r.getStatus() == Status.PROCESSING || r.hasAttemptedTargets())) {
                throw new BusinessException(ErrorCode.PASSWORD_RESET_IN_PROGRESS);
            }
        }
    }

    private void apply(User user, PasswordHashes hashes) {
        user.updatePassword(hashes.web());
        user.changeUbuntuPasswordHash(hashes.ubuntu());
        // Redis 세션 변경은 DB commit 이후 afterApplied에서 실행한다.
    }

    /** 비밀번호는 이미 바뀌었으므로 뒤처리가 실패해도 적용을 실패로 돌리지 않는다. */
    private void afterApplied(ChangeRequestDecision applied, Long userId) {
        try {
            tokenService.logout(userId);
            // 잊은 비밀번호로 실패를 쌓아 잠긴 사용자가 새 비밀번호로 바로 들어올 수 있게 한다.
            userLoginService.clearFailedAttempts(applied.email());
        } catch (RuntimeException e) {
            log.warn("[passwordReset] 적용 후 세션 종료 또는 로그인 실패 횟수 삭제 실패", e);
        }
        notifier.applied(applied);
    }

    private static void requireActive(User user) {
        if (!user.getIsActive()) {
            throw new BusinessException(ErrorCode.USER_ALREADY_INACTIVE);
        }
    }

    private Long userIdOf(Long changeRequestId) {
        return resetRepository.findUserIdByChangeRequestId(changeRequestId)
                .orElseThrow(() -> new EntityNotFoundException(ErrorCode.PASSWORD_RESET_REQUEST_NOT_FOUND));
    }

    private User lockUser(Long userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new EntityNotFoundException(ErrorCode.USER_NOT_FOUND));
    }

    private PasswordResetRequest lockReset(Long changeRequestId) {
        return resetRepository.findByChangeRequestIdForUpdate(changeRequestId)
                .orElseThrow(() -> new EntityNotFoundException(ErrorCode.PASSWORD_RESET_REQUEST_NOT_FOUND));
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }
}
