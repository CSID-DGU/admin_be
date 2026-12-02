package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.requests.job.JobResults;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.global.alert.AlertDeduplicator;
import DGU_AI_LAB.admin_be.domain.requests.service.AdminRequestCommandService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 승인 때 등록한 생성 작업의 결과를 신청(PROCESSING)에 반영한다. 승인 API가 작업만 등록하고 바로 돌아오므로,
 * 계정·컨테이너가 실제로 만들어졌는지는 이 폴러가 확인한다. 공통 규칙은 {@link JobResultPoller}.
 */
@Component
public class ProvisionJobPoller extends JobResultPoller {

    private final AdminRequestCommandService adminRequestCommandService;

    public ProvisionJobPoller(RequestRepository requestRepository, JobClient jobClient, AlertDeduplicator alertDeduplicator,
                              AdminRequestCommandService adminRequestCommandService) {
        super(requestRepository, jobClient, alertDeduplicator, Status.PROCESSING, JobResults.KIND_PROVISION);
        this.adminRequestCommandService = adminRequestCommandService;
    }

    @Scheduled(fixedDelayString = "${operations.provision.poll-ms:3000}")
    public void pollProvisionJobs() {
        pollOnce();
    }

    @Override
    protected boolean acceptsResult(Request request, JobResultResponseDTO result) {
        if (request.getPendingApprovalIdentity() == null) {
            // 기존 요청이나 일반 등록도 확인된 작업 번호가 있으면 원래 폴링 경로를 사용한다.
            if (request.getJobId() != null || result == null) return true;
            if (result.username() != null || result.approvalIdentity() != null) {
                return result.matchesApproval(request.getRequestId(), request.getUbuntuUsername(), null, null);
            }
            // 발급한 작업 번호와 소유자 모두 모르는 과거 SUCCESS는 이 신청에 적용하지 않는다.
            return !JobResults.PHASE_SUCCESS.equals(result.phase());
        }
        if (result == null || !result.matchesApproval(request.getRequestId(), request.getUbuntuUsername(), request.getPendingApprovalIdentity(), request.getApprovalRetryAfterJobId())) {
            return false;
        }
        return request.getJobId() != null || adminRequestCommandService.recoverStrictJobId(request.getRequestId(), result);
    }

    @Override
    protected void onSuccess(Request request, JobResultResponseDTO result) {
        adminRequestCommandService.completeApprovalJob(request.getRequestId(), result.result());
    }

    @Override
    protected void onFailure(Request request, JobResultResponseDTO result) {
        if (request.getPendingApprovalIdentity() != null && !Boolean.TRUE.equals(result.approvalRetrySafe())) {
            adminRequestCommandService.reportDegradedApprovalJob(request.getRequestId(), result);
            return;
        }
        adminRequestCommandService.failApprovalJob(request.getRequestId(), result);
    }

    /**
     * 되돌리면 컨테이너는 살아 있는데 신청만 PENDING이 되고, 재승인 때 컨테이너가 하나 더 만들어진다.
     * 자원을 남긴 실패와 결과 불명은 관리자 안내 문구가 달라 나눠 알린다.
     */
    @Override
    protected void onUnresolved(Request request, JobResultResponseDTO result) {
        if (request.getPendingApprovalIdentity() != null && JobResults.PHASE_FAIL.equals(result.phase())
                && Boolean.TRUE.equals(result.approvalRetrySafe())) {
            // 읽기 전용 사전 검사에서만 재시도를 소진한 FAIL도 Config가 안전하다고 확인할 수 있다.
            adminRequestCommandService.failApprovalJob(request.getRequestId(), result);
        } else if (JobResults.isDegraded(result)) {
            adminRequestCommandService.reportDegradedApprovalJob(request.getRequestId(), result);
        } else {
            adminRequestCommandService.reportUnknownApprovalJob(request.getRequestId(), result);
        }
    }

    /**
     * 대표 사례: 회수됐다 돌아온 사용자가 다른 uid로 성공해 {@code completeApprovalJob}이
     * UBUNTU_ACCOUNT_ALREADY_ASSIGNED로 실패하는 경우 — 원인이 해소될 때까지 매 바퀴 반복될 수 있어
     * 작업마다 한 번은 관리자에게 알린다. 상태는 건드리지 않는다(공통 뼈대의 기본 정책과 동일).
     */
    @Override
    protected void onApplyFailed(Request request, Exception e) {
        adminRequestCommandService.reportApplyFailure(request.getRequestId(), e.getMessage());
    }
}
