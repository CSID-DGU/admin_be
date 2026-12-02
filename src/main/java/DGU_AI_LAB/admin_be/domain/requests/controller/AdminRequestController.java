package DGU_AI_LAB.admin_be.domain.requests.controller;

import DGU_AI_LAB.admin_be.domain.adminActionLog.AdminAction;
import DGU_AI_LAB.admin_be.domain.adminActionLog.AdminActionType;
import DGU_AI_LAB.admin_be.domain.requests.job.JobHistoryService;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApprovalRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RejectionRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApproveRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RejectRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RestartPodRequestDTO;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;

import DGU_AI_LAB.admin_be.domain.requests.controller.docs.AdminRequestApi;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApproveRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.MigratePodRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RejectRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.ContainerInfoDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.ResourceUsageDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.SaveRequestResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.service.AdminRequestCommandService;
import DGU_AI_LAB.admin_be.domain.requests.service.AdminRequestQueryService;
import DGU_AI_LAB.admin_be.domain.requests.service.PodMigrationService;
import DGU_AI_LAB.admin_be.domain.requests.service.RequestExpiryService;
import DGU_AI_LAB.admin_be.global.common.SuccessResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/requests")
public class AdminRequestController implements AdminRequestApi {

    private final AdminRequestCommandService adminRequestCommandService;
    private final AdminRequestQueryService adminRequestQueryService;
    private final PodMigrationService podMigrationService;
    private final JobHistoryService jobHistoryService;
    private final RequestExpiryService requestExpiryService;


    /**
     * 모든 요청 목록 조회 (관리자용)
     * 모든 상태의 Request 목록을 반환합니다.
     */
    @GetMapping
    public ResponseEntity<SuccessResponse<?>> getRequests(
            @RequestParam(required = false) List<Status> status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime createdFrom) {
        List<SaveRequestResponseDTO> requests = adminRequestQueryService.getRequests(status, createdFrom);
        return SuccessResponse.ok(requests);
    }

    @GetMapping("/status-counts")
    public ResponseEntity<SuccessResponse<?>> getRequestStatusCounts(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime createdFrom) {
        return SuccessResponse.ok(adminRequestQueryService.getRequestStatusCounts(createdFrom));
    }

    @GetMapping("/{requestId}")
    public ResponseEntity<SuccessResponse<?>> getRequest(@PathVariable Long requestId) {
        return SuccessResponse.ok(adminRequestQueryService.getRequest(requestId));
    }

    @GetMapping("/usage")
    public ResponseEntity<SuccessResponse<?>> getAllResourceUsage() {
        List<ResourceUsageDTO> usage = adminRequestQueryService.getAllFulfilledResourceUsage();
        return SuccessResponse.ok(usage);
    }

    @GetMapping("/containers")
    public ResponseEntity<SuccessResponse<?>> getAllActiveContainers(
            @RequestParam(defaultValue = "false") boolean includeWaitingTests) {
        List<ContainerInfoDTO> containers = adminRequestQueryService.getAllActiveContainers(includeWaitingTests);
        return SuccessResponse.ok(containers);
    }


    @AdminAction(value = AdminActionType.REQUEST_APPROVE, targetId = "requestId")
    @PostMapping("/{requestId}/approval")
    public ResponseEntity<SuccessResponse<?>> approveRequest(@PathVariable Long requestId,
                                                             @AuthenticationPrincipal(expression = "userId") Long adminUserId,
                                                             @RequestBody @Valid ApprovalRequestDTO dto) {
        if (dto.existingHome() != null) {
            throw new BusinessException("기존 홈 승인은 /approval/existing-home 경로를 사용해 주세요.", ErrorCode.INVALID_INPUT_VALUE);
        }
        return approve(requestId, adminUserId, dto);
    }

    @Operation(summary = "기존 홈과 UID/GID를 확인해 신청 승인",
            description = "기존 홈이 있는 사용자에 대해 확인한 UID/GID와 기본 그룹으로 작업을 등록합니다.")
    @AdminAction(value = AdminActionType.REQUEST_APPROVE, targetId = "requestId")
    @PostMapping("/{requestId}/approval/existing-home")
    public ResponseEntity<SuccessResponse<?>> approveExistingHome(@PathVariable Long requestId,
                                                                  @AuthenticationPrincipal(expression = "userId") Long adminUserId,
                                                                  @RequestBody @Valid ApprovalRequestDTO dto) {
        if (dto.existingHome() == null) {
            throw new BusinessException("기존 홈 승인에는 확인한 UID/GID와 기본 그룹이 필요합니다.", ErrorCode.INVALID_INPUT_VALUE);
        }
        return approve(requestId, adminUserId, dto);
    }

    private ResponseEntity<SuccessResponse<?>> approve(Long requestId, Long adminUserId, ApprovalRequestDTO dto) {
        if (adminUserId == null) { // 지도교수 승인 확인 기록은 승인한 관리자가 있어야 남는다. 비우면 조용히 빠진다.
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        SaveRequestResponseDTO responseDto = adminRequestCommandService.approveRequest(
                new ApproveRequestDTO(requestId, dto.imageId(), dto.resourceGroupId(), dto.adminComment(), adminUserId, dto.existingHome()));
        return SuccessResponse.accepted(responseDto);
    }

    @AdminAction(value = AdminActionType.REQUEST_REJECT, targetId = "requestId")
    @PostMapping("/{requestId}/rejection")
    public ResponseEntity<SuccessResponse<?>> rejectRequest(@PathVariable Long requestId,
                                                            @RequestBody @Valid RejectionRequestDTO dto) {
        SaveRequestResponseDTO responseDto = adminRequestCommandService.rejectRequest(
                new RejectRequestDTO(requestId, dto.adminComment()));
        return SuccessResponse.ok(responseDto);
    }

    @GetMapping("/{requestId}/job-steps")
    public ResponseEntity<SuccessResponse<?>> getJobSteps(@PathVariable Long requestId) {
        // 신청 조회 트랜잭션을 config-server 호출 동안 붙잡지 않도록 생성 시각만 먼저 받는다.
        return SuccessResponse.ok(jobHistoryService.getJobHistory(
                requestId, adminRequestQueryService.getRequestCreatedAt(requestId)));
    }

    @GetMapping("/{requestId}/provisioning-status")
    public ResponseEntity<SuccessResponse<?>> getProvisioningStatus(@PathVariable Long requestId) {
        return SuccessResponse.ok(jobHistoryService.getProvisioningStatus(requestId));
    }

    @AdminAction(value = AdminActionType.REQUEST_MIGRATE, targetId = "requestId")
    @PostMapping("/{requestId}/migrations")
    public ResponseEntity<SuccessResponse<?>> startMigration(@PathVariable Long requestId,
                                                             @RequestBody @Valid MigratePodRequestDTO dto) {
        podMigrationService.startMigration(requestId, dto);
        return SuccessResponse.accepted(null);
    }

    /** 현재 노드에서 컨테이너를 다시 만든다. 결과는 마지막 마이그레이션 결과로 확인한다. */
    @AdminAction(value = AdminActionType.REQUEST_RESTART, targetId = "requestId")
    @PostMapping("/{requestId}/restarts")
    public ResponseEntity<SuccessResponse<?>> startRestart(@PathVariable Long requestId,
                                                           @RequestBody(required = false) RestartPodRequestDTO dto) {
        podMigrationService.startRestart(requestId, dto);
        return SuccessResponse.accepted(null);
    }

    @GetMapping("/{requestId}/migrations/latest")
    public ResponseEntity<SuccessResponse<?>> getLatestMigration(@PathVariable Long requestId) {
        return SuccessResponse.ok(podMigrationService.getLatestMigration(requestId));
    }

    /**
     * 컨테이너 하나만 회수한다. 우분투 계정과 홈 디렉터리는 남고, 같은 사용자의 다른 컨테이너는
     * 건드리지 않는다. 계정까지 회수하려면 사용자 관리의 계정 회수(DELETE /api/admin/users/{id}/ubuntu-account)를
     * 쓴다 — 그쪽은 그 사용자의 컨테이너를 전부 정리한다.
     */
    @AdminAction(value = AdminActionType.CONTAINER_DELETE, targetId = "requestId")
    @DeleteMapping("/{requestId}/container")
    public ResponseEntity<SuccessResponse<?>> deleteContainer(@PathVariable Long requestId) {
        requestExpiryService.deleteContainerByAdmin(requestId);
        return SuccessResponse.accepted(null);
    }

    /**
     * 컨테이너 회수가 DEGRADED·UNKNOWN으로 끝나 EXPIRING에 멈춘 신청을, 관리자가 클러스터를 직접 확인한
     * 뒤 강제로 완료 처리한다. API 자체는 자원 존재를 재확인하지 않는다.
     */
    @AdminAction(value = AdminActionType.CONTAINER_FORCE_COMPLETE, targetId = "requestId")
    @PostMapping("/{requestId}/container/force-complete")
    public ResponseEntity<SuccessResponse<?>> forceCompleteRevoke(@PathVariable Long requestId) {
        requestExpiryService.forceCompleteRevoke(requestId);
        return SuccessResponse.ok(null);
    }
}
