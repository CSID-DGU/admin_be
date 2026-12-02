package DGU_AI_LAB.admin_be.domain.requests.service;

import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApproveRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * 대기 중인 테스트 신청을 계정당 한 건씩 기존 승인 경로로 넘긴다. 한 계정에 생성 작업을 동시에 둘 이상
 * 등록하면 안 되므로(AdminRequestCommandService#approveRequest) 앞 건이 끝난(FULFILLED/실패) 뒤에 다음을 승인한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TestPodApprovalQueue {

    private final RequestRepository requestRepository;
    private final AdminRequestCommandService adminRequestCommandService;

    // shortcut: 재시도 횟수는 메모리에만 둔다(재기동하면 0부터), 영속이 필요하면 requests에 칸을 추가
    static final int MAX_ATTEMPTS = 3;
    private final Map<Long, Integer> attempts = new HashMap<>();

    // 다시 해도 같은 결과인 사유만 바로 거절한다. 그 밖(POD_CREATION_FAILED, USER_APPROVAL_ALREADY_IN_PROGRESS 등)은 재시도 한도 경로로 간다.
    private static final Set<ErrorCode> PERMANENT = EnumSet.of(ErrorCode.INVALID_REQUEST_STATUS,
            ErrorCode.UBUNTU_ACCOUNT_RELEASING, ErrorCode.PASSWORD_RESET_IN_PROGRESS, ErrorCode.USER_NOT_FOUND);

    @Scheduled(fixedDelayString = "${operations.test-pod.queue-ms:5000}")
    public void drain() {
        List<Request> waiting = requestRepository.findAllByTestTrueAndStatusOrderByRequestIdAsc(Status.PENDING);
        Set<Long> handledUsers = new HashSet<>();
        for (Request req : waiting) {
            Long userId = req.getUser().getUserId();
            if (!handledUsers.add(userId)
                    || requestRepository.existsByUser_UserIdAndStatus(userId, Status.PROCESSING)) {
                continue;
            }
            if (req.getExpiresAt().isBefore(LocalDateTime.now())) {
                giveUp(req, "만료됨");
            } else if (attempts.merge(req.getRequestId(), 1, Integer::sum) > MAX_ATTEMPTS) {
                String reason = req.lastTestRetryReason();
                String summary = "테스트 Pod 생성 " + MAX_ATTEMPTS + "회 실패";
                giveUp(req, reason == null ? summary : summary + " — " + reason);
            } else {
                approve(req);
            }
        }
    }

    private void giveUp(Request req, String reason) {
        try {
            adminRequestCommandService.failPendingTestPod(req.getRequestId(), reason);
            attempts.remove(req.getRequestId());
        } catch (RuntimeException e) {
            log.error("테스트 Pod 실패 처리 중 오류 requestId={}", req.getRequestId(), e);
        }
    }

    private void approve(Request req) {
        Long id = req.getRequestId();
        try {
            adminRequestCommandService.approveRequest(new ApproveRequestDTO(
                    id, req.getContainerImage().getImageId(), req.getResourceGroup().getRsgroupId(), null));
        } catch (BusinessException e) {
            String reason = TestPodFailureReason.fromRegistration(e);
            if (!PERMANENT.contains(e.getErrorCode())) {
                recordRetryReason(id, reason);
                log.warn("테스트 Pod 승인 실패, 다음 주기에 다시 시도 requestId={}: {}", id, e.getMessage());
                return;
            }
            log.warn("테스트 Pod 승인 실패, 거절 처리 requestId={}: {}", id, e.getMessage());
            giveUp(req, reason);
        } catch (RuntimeException e) {
            log.error("테스트 Pod 승인 중 오류, 다음 주기에 다시 시도 requestId={}", id, e);
            recordRetryReason(id, TestPodFailureReason.fromRegistration(e));
        }
    }

    private void recordRetryReason(Long id, String reason) {
        try {
            adminRequestCommandService.recordTestRetryReasonIfPending(id, reason);
        } catch (RuntimeException e) {
            log.error("테스트 Pod 재시도 사유 저장 실패 requestId={}", id, e);
        }
    }
}
