package DGU_AI_LAB.admin_be.domain.requests.service;

import DGU_AI_LAB.admin_be.global.alert.AlertDeduplicator;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.requests.job.JobResults;
import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.alarm.service.RequestChannelNotifier;
import DGU_AI_LAB.admin_be.domain.alarm.service.UserGuideMailer;
import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.containerImage.repository.ContainerImageRepository;
import DGU_AI_LAB.admin_be.domain.groups.service.PendingGroupService;
import DGU_AI_LAB.admin_be.domain.pod.entity.PodExternalPort;
import DGU_AI_LAB.admin_be.domain.pod.repository.PodExternalPortRepository;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApproveRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApprovalRequestDTO.ExistingHome;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ProvisionRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RejectRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.UserCreationRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.CreatePodResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.SaveRequestResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.ProvisionApprovalIdentity;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.RequestGroup;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.resourceGroups.repository.ResourceGroupRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.PasswordResetRequestRepository;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.domain.warnings.service.SuspensionGuard;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.cluster.ClusterId;
import DGU_AI_LAB.admin_be.global.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
// 모든 공개 메서드가 config-server 호출이나 알림 전송을 끼고 있어 바깥 트랜잭션을 열지 않는다. 상태를 바꾸는
// 구간만 TransactionTemplate으로 짧게 묶는다.
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class AdminRequestCommandService {

    /** 승인 첫 트랜잭션이 정한 것. 트랜잭션이 끝난 뒤 등록 요청과 응답에 쓴다. */
    private record ApprovalPreparation(Long userId, String username, String serverName,
                                       UserCreationRequestDTO creation, SaveRequestResponseDTO response, ProvisionApprovalIdentity expected, Long retryAfterJobId) {
    }

    /** 생성 결과 반영 트랜잭션의 결과. saved가 null이고 groupProblem도 null이면 상태가 바뀌어 반영하지 않은 것이다. */
    private record ApprovalOutcome(Request saved, String groupProblem) {
        static final ApprovalOutcome SKIPPED = new ApprovalOutcome(null, null);
    }

    private record Rejection(Request request, SaveRequestResponseDTO response) {
    }

    private final AlarmService alarmService;
    private final RequestChannelNotifier requestChannelNotifier;
    private final UserGuideMailer userGuideMailer;

    private final RequestRepository requestRepository;
    private final UserRepository userRepository;
    private final SuspensionGuard suspensionGuard;
    private final PasswordResetRequestRepository passwordResetRequestRepository;
    private final ContainerImageRepository containerImageRepository;
    private final ResourceGroupRepository resourceGroupRepository;
    private final PodExternalPortRepository podExternalPortRepository;
    private final JobClient jobClient;
    private final PendingGroupService pendingGroupService;
    private final PlatformTransactionManager transactionManager;

    // 계정 존재 확인~생성~UID 커밋 구간을 userId별로 직렬화한다. 이 구간은 짧은 DB
    // 트랜잭션 두 개(확인용/커밋용) 사이에 config-server HTTP 호출이 끼어 있어, User 행을
    // 커밋 시점에만 잠그는 것으로는 안 막힌다 — 확인 시점에 잠갔다 바로 풀면, 그 직후
    // 같은 사용자의 다른 신청을 승인하는 스레드가 잠금 해제 틈을 비집고 들어와 똑같이
    // "계정 없음"을 보고 계정 생성 API를 중복 호출할 수 있다(치명적이진 않다 — 한쪽은
    // config-server 409로 실패해 PENDING으로 되돌아가고 재시도하면 정상적으로 재사용하지만,
    // 관리자 입장에선 불필요한 승인 실패로 보인다). admin_be가 단일 인스턴스로만 배포되므로
    // in-process 락으로 충분하다.
    //
    // 사용자마다 잠금 객체를 하나씩 쌓으면 한 번도 지워지지 않아 사용자 수만큼 커진다. 쓰고 나서 지우는 방식은
    // 기다리던 스레드와 새로 온 스레드가 서로 다른 객체를 잡는 틈이 생기므로, 고정 개수의 잠금을 userId로
    // 나눠 쓴다(lock striping). 다른 사용자가 같은 칸에 걸리면 잠깐 순서를 기다릴 뿐 결과는 같다.
    static final int APPROVAL_LOCK_STRIPES = 64;
    private final Object[] approvalLocks = newApprovalLocks();

    // 성공 결과를 받지 못해 반영을 멈춘 신청은 폴러가 매 바퀴 다시 부른다. 같은 알림이 반복되지 않게 한다.
    private final AlertDeduplicator alertDeduplicator;

    private static Object[] newApprovalLocks() {
        Object[] locks = new Object[APPROVAL_LOCK_STRIPES];
        for (int i = 0; i < locks.length; i++) {
            locks[i] = new Object();
        }
        return locks;
    }

    static int approvalLockStripe(Long userId) {
        return Math.floorMod(Long.hashCode(userId), APPROVAL_LOCK_STRIPES);
    }

    private Object approvalLockFor(Long userId) {
        return approvalLocks[approvalLockStripe(userId)];
    }

    /**
     * 사용 신청을 승인한다. config-server에 생성 작업만 등록하고 바로 돌아온다. 계정과 컨테이너는
     * config-server의 제어기가 단계별로 만들고, 작업 결과 폴러(ProvisionJobPoller)가 그 결과를
     * {@link #completeApprovalJob}/{@link #failApprovalJob}으로 신청에 반영한다. 이 메서드가 정상 반환한
     * 시점의 신청은 아직 PROCESSING이다.
     *
     * <p>baseline·noprobe·full 세 방식이 모두 이 경로를 쓴다. 방식 차이(재시도, 결과 확인, 접근 시험)는
     * config-server 제어기의 실행 방식에서만 난다. 옛 동기 승인 경로는 {@code legacy-sync} 태그에 남아 있다.
     *
     * <p>같은 사용자의 신청 두 건을 동시에 승인하면, 등록 요청을 보내기 전 서로를 볼 수 있게 같은 사용자
     * 단위로 직렬화하고(아래 {@code approvalLockFor}) 자기 차례가 왔을 때 그 사용자의 다른 신청이 이미
     * PROCESSING인지 확인한다. 있으면 등록을 보내지 않고 그 자리에서 PENDING으로 되돌린다(#607) —
     * 그러지 않으면 돌아온 사용자(config-server CSID-DGU/admin_infra-proposed#204, expected_uid로 예전
     * uid를 요청)의 경우 config-server가 "번호가 같으니 이어받기"로 보고 둘 다 성공시켜, 계정 하나에
     * 컨테이너 두 개가 붙는 상태가 될 수 있다.
     */
    public SaveRequestResponseDTO approveRequest(ApproveRequestDTO dto) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        ApprovalPreparation prepared = tx.execute(status -> {
            Request req = requestRepository.findByIdForUpdate(dto.requestId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
            if (req.getStatus() != Status.PENDING) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST_STATUS);
            }
            // 관리자가 고른 이미지/자원그룹/코멘트는 작업이 끝난 뒤 다른 스레드가 확정하므로 지금 남겨 둔다.
            ContainerImage image = containerImageRepository.findById(dto.imageId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
            ResourceGroup resourceGroup = resourceGroupRepository.findById(dto.resourceGroupId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
            requireSameApprovalCluster(req, resourceGroup);
            Request.ProvisionApproval prior = req.getApproval();
            Long retryAfterJobId = prior == null ? null : prior.retryableFailureJobId();
            if (retryAfterJobId != null && dto.existingHome() == null) {
                throw new BusinessException(ErrorCode.APPROVAL_IDENTITY_CONFLICT);
            }
            req.markAsProcessing(); // 다른 관리자의 중복 승인 시도 차단
            req.prepareAsyncApproval(image, resourceGroup, dto.adminComment());
            if (dto.professorApprovedByAdminId() != null) {
                req.confirmProfessorApproval(dto.professorApprovedByAdminId());
            }

            // 비밀번호 재설정 승인과 같은 사용자 행 잠금으로 직렬화한다 — 잠금 없이 읽으면 교체 직전의 옛 해시로
            // 계정이 만들어질 수 있다(재설정 승인은 PROCESSING 신청이 있으면 거절한다).
            User owner = userRepository.findByIdForUpdate(req.getUser().getUserId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            // 이용 정지 중에는 새 컨테이너를 만들지 않는다. 신청은 대기로 남아 정지가 끝난 뒤 승인할 수 있다.
            suspensionGuard.requireNotSuspendedLocked(owner.getUserId());
            // 계정 회수가 도는 중이면 새 컨테이너가 곧 지워질 계정을 쓰게 된다. 회수가 끝난 뒤 승인하면 되살린다.
            if (owner.isReleasingUbuntuAccount(req.getServerName())) {
                throw new BusinessException(ErrorCode.UBUNTU_ACCOUNT_RELEASING);
            }
            // 비밀번호 교체 작업이 도는 중이면 이 컨테이너만 옛 비밀번호로 만들어진다. 교체가 끝난 뒤 승인한다.
            if (!passwordResetRequestRepository.findAllByUserIdAndStatusForShare(
                    owner.getUserId(), Status.PROCESSING).isEmpty()) {
                throw new BusinessException(ErrorCode.PASSWORD_RESET_IN_PROGRESS);
            }
            // 그룹은 신청·사용자 행 다음에 잠근다(교착 방지 순서). 승인 대기 그룹(gid 없음)은 이름만 보내고,
            // config-server 가 이 작업에서 gid 를 발급해 만든다. 결과의 gid 는 completeApprovalJob 이 채운다.
            if (dto.existingHome() != null) {
                // 자동 테스트 신청 재시도는 신뢰한 입력을 별도로 보관하지 않는다.
                if (req.isTest()) {
                    throw new BusinessException("기존 홈 연결은 일반 신청의 관리자 승인에서만 사용할 수 있습니다.", ErrorCode.INVALID_INPUT_VALUE);
                }
                requireMatchingExistingIdentity(owner, req.getServerName(), dto.existingHome());
            }
            List<UserCreationRequestDTO.SupplementaryGroup> supplementaryGroups = pendingGroupService.lockForApproval(req)
                    .stream()
                    .map(g -> new UserCreationRequestDTO.SupplementaryGroup(g.getGroupName(), g.getUbuntuGid()))
                    .toList();
            UserCreationRequestDTO creation = new UserCreationRequestDTO(
                    dto.requestId(),
                    req.getUbuntuUsername(),
                    owner.getUbuntuPasswordHash(),
                    req.getUser().getName(),
                    req.getUbuntuUsername(),
                    false,
                    supplementaryGroups,
                    dto.existingHome() == null ? previousUbuntuUid(owner, req.getServerName()) : dto.existingHome().expectedUid()
            );
            // 응답은 트랜잭션 안에서 만든다. 밖에서 만들면 DTO가 새로 읽는 lazy 연관(예: user.userGroups)마다
            // 초기화 목록을 따로 맞춰야 하고, 빠뜨리면 승인은 진행됐는데 관리자는 500을 받는다.
            ProvisionApprovalIdentity expected = dto.existingHome() == null ? null
                    : ProvisionRegisterRequestDTO.withExistingHome(creation, dto.existingHome(),
                            owner.hasUbuntuAccount(req.getServerName())).approvalIdentity();
            req.expectApproval(expected, retryAfterJobId);
            return new ApprovalPreparation(req.getUser().getUserId(), req.getUbuntuUsername(),
                    req.getServerName(), creation, SaveRequestResponseDTO.fromEntity(req), expected, retryAfterJobId);
        });
        Long requestId = dto.requestId();
        Long userId = prepared.userId();
        String username = prepared.username();
        String serverName = prepared.serverName();

        // 이미 리눅스 계정이 있는 사용자면 계정 정보를 빼고 등록한다 — 그래야 제어기가 계정 단계를
        // 건너뛰고 컨테이너만 만들어, 기존 홈 디렉터리를 그대로 물려받는다.
        //
        // "계정 있어?" 확인부터 등록 요청을 보내는 것까지를 사용자 단위로 통째로 직렬화한다(#607). 확인만
        // 잠그고 등록은 잠금 밖에서 보내면, 같은 사용자의 신청 두 건이 동시에 "계정 없음"을 보고 각자
        // 등록을 보낼 수 있다. 처음 계정을 만드는 사용자는 config-server가 뒤쪽을 거절해 안전하지만,
        // 돌아온 사용자(expected_uid로 예전 uid를 요청)는 번호가 같아 "이어받기"로 보고 둘 다 성공시켜
        // 계정 하나에 컨테이너 두 개가 붙을 수 있다.
        Long jobId;
        ProvisionApprovalIdentity submitted;
        synchronized (approvalLockFor(userId)) {
            // 내 차례가 왔을 때, 같은 사용자의 다른 신청이 이미 등록 중(PROCESSING)이면 나는 등록을
            // 보내지 않고 물러난다 — 앞선 신청이 끝난 뒤 다시 승인하면 그때는 계정이 생겨 있어 정상적으로
            // 재사용 경로를 탄다.
            // 앞선 신청이 DEGRADED 등으로 PROCESSING에 멈춰 있으면 저절로 끝나지 않으므로, 관리자가 찾아
            // 정리할 수 있게 막고 있는 신청 번호를 로그에 남긴다.
            List<Long> blockingRequestIds = requestRepository.findAllByUser_UserIdAndStatus(userId, Status.PROCESSING)
                    .stream().map(Request::getRequestId).filter(id -> !id.equals(requestId)).toList();
            if (!blockingRequestIds.isEmpty()) {
                revertToPendingIfStillProcessing(requestId, serverName);
                throw new BusinessException(String.format(
                        "requestId=%d 승인 거절: 같은 사용자의 신청 %s이(가) PROCESSING", requestId, blockingRequestIds),
                        ErrorCode.USER_APPROVAL_ALREADY_IN_PROGRESS);
            }
            boolean reuseAccount;
            try {
                reuseAccount = Boolean.TRUE.equals(tx.execute(status -> {
                    User owner = userRepository.findByIdForUpdate(userId)
                            .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
                    if (dto.existingHome() != null) {
                        // 대기 중 앞선 승인 작업이 계정 번호를 확정했을 수 있다.
                        requireMatchingExistingIdentity(owner, serverName, dto.existingHome());
                    }
                    return owner.hasUbuntuAccount(serverName);
                }));
            } catch (BusinessException e) {
                revertToPendingIfStillProcessing(requestId, serverName);
                throw e;
            }

            // 계정을 새로 만드는 경우의 그룹은 작업이 계정을 만들 때 함께 넣는다.
            // 재사용 계정의 경우, config-server의 provision 제어기가 Pod 생성 후 그룹을 추가하므로
            // 여기서는 그룹 정보를 구성만 하고 로컬 호출은 하지 않는다.
            List<UserCreationRequestDTO.SupplementaryGroup> requestGroupsToAdd =
                    prepared.creation().supplementaryGroups();

            ProvisionRegisterRequestDTO body;
            if (dto.existingHome() != null) {
                body = ProvisionRegisterRequestDTO.withExistingHome(prepared.creation(), dto.existingHome(), reuseAccount, prepared.retryAfterJobId());
                ProvisionApprovalIdentity outgoing = body.approvalIdentity();
                if (!outgoing.equals(prepared.expected())) {
                    tx.executeWithoutResult(status -> {
                        Request locked = requestRepository.findByIdForUpdate(requestId).orElseThrow();
                        if (locked.getStatus() != Status.PROCESSING || !prepared.expected().equals(locked.getPendingApprovalIdentity())) {
                            throw new BusinessException(ErrorCode.INVALID_REQUEST_STATUS);
                        }
                        locked.expectApproval(outgoing, prepared.retryAfterJobId());
                    });
                }
            } else if (reuseAccount) {
                body = ProvisionRegisterRequestDTO.podOnly(requestId, username, requestGroupsToAdd);
            } else {
                body = ProvisionRegisterRequestDTO.withAccount(prepared.creation());
            }
            submitted = body.approvalIdentity();
            jobId = registerProvisionJob(body, requestId, username, serverName);
        }
        // 결과 폴러가 이 번호의 결과만 반영하게 남긴다. 그 사이 상태가 바뀌었으면(거절 등) 건드리지 않는다.
        new TransactionTemplate(transactionManager).execute(status -> {
            requestRepository.findByIdForUpdate(requestId)
                    .filter(r -> r.getStatus() == Status.PROCESSING && isSameApproval(r, submitted, prepared.retryAfterJobId()))
                    .filter(r -> r.getJobId() == null || Objects.equals(r.getJobId(), jobId))
                    .ifPresent(r -> r.recordJob(jobId));
            return null;
        });

        return prepared.response();
    }

    /**
     * 신청 시 확정한 클러스터는 승인 시점의 자원그룹 선택으로 바뀌지 않는다. 바뀌면 FARM 그룹을 LAB
     * provision에 싣거나 이후 회수·폴링을 다른 Config Server로 보내므로 상태 변경 전에 거절한다.
     */
    private static void requireSameApprovalCluster(Request request, ResourceGroup selectedResourceGroup) {
        try {
            String requestCluster = ClusterId.canonical(request.getServerName());
            String selectedCluster = ClusterId.canonical(selectedResourceGroup.getServerName());
            if (!requestCluster.equals(selectedCluster)) {
                throw new BusinessException(
                        "신청 클러스터(" + requestCluster + ")와 승인 자원그룹 클러스터("
                                + selectedCluster + ")가 다릅니다.",
                        ErrorCode.INVALID_INPUT_VALUE);
            }
        } catch (IllegalArgumentException e) {
            throw new BusinessException(
                    "신청 또는 승인 자원그룹의 클러스터 식별자가 올바르지 않습니다.",
                    ErrorCode.INVALID_INPUT_VALUE,
                    e);
        }
    }

    private void requireMatchingExistingIdentity(User owner, String server, ExistingHome identity) {
        Long uid = owner.ubuntuUidOn(server);
        Long gid = owner.ubuntuGidOn(server);
        if ((uid != null && !uid.equals(identity.expectedUid())) || (gid != null && !gid.equals(identity.expectedGid()))
                || userRepository.isUbuntuUidAssignedToOther(ClusterId.canonical(server), identity.expectedUid(), owner.getUserId())) {
            throw new BusinessException("확인한 기존 UID/GID가 이 서버의 Provi 계정 기록과 일치하지 않습니다.", ErrorCode.INVALID_INPUT_VALUE);
        }
    }

    /** 등록 응답과 첫 조회가 모두 유실된 뒤의 폴링도 원래 승인 입력과 대조하고 해당 작업 번호만 기록한다. */
    public boolean recoverStrictJobId(Long requestId, JobResultResponseDTO result) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactionManager).execute(status -> {
            Request locked = requestRepository.findByIdForUpdate(requestId).orElse(null);
            if (locked == null || locked.getStatus() != Status.PROCESSING || locked.getPendingApprovalIdentity() == null
                    || !result.matchesApproval(requestId, locked.getUbuntuUsername(), locked.getPendingApprovalIdentity(), locked.getApprovalRetryAfterJobId())
                    || JobResults.isFromOtherJob(locked.getJobId(), result)) return false;
            locked.recordJob(result.jobId());
            return true;
        }));
    }

    private Long registerProvisionJob(ProvisionRegisterRequestDTO body, Long requestId, String username, String serverName) {
        try {
            Long jobId = jobClient.registerProvision(serverName, body);
            if (body.approvalIdentity() != null && (jobId == null || jobId <= 0)) {
                throw new BusinessException(ErrorCode.POD_CREATION_FAILED);
            }
            return jobId;
        } catch (Exception e) {
            if (e instanceof BusinessException rejection && rejection.getErrorCode() == ErrorCode.APPROVAL_IDENTITY_CONFLICT) {
                revertUnconfirmedAttempt(requestId, body.approvalIdentity(), body.retryAfterJobId());
                throw rejection;
            }
            return registeredJobDespiteFailure(requestId, username, serverName, body.approvalIdentity(), body.retryAfterJobId(), e);
        }
    }

    /**
     * 등록 응답을 받지 못했을 때 같은 승인으로 이미 등록된 작업인지 확인한다. 응답만 늦었거나(타임아웃) 앞선 승인이
     * 남긴 작업이 아직 도는 경우(409) 작업은 config-server에 있다 — 그때 신청을 되돌리면 그 작업이 만든 컨테이너를
     * 어떤 신청도 가리키지 않게 된다.
     *
     * @return 도는 중인 작업 번호. 이 신청은 PROCESSING으로 두고 결과 폴러가 이어받는다.
     * @throws RuntimeException 작업이 없거나 끝났으면 PENDING으로 되돌린 뒤, 작업 상태를 모르면 되돌리지 않고
     *                          (재조정 스케줄러가 작업 상태를 보고 판단한다) 원래 오류를 던진다
     */
    private Long registeredJobDespiteFailure(Long requestId, String username, String serverName,
                                            ProvisionApprovalIdentity expected, Long generation, Exception cause) {
        if (JobResults.neverReachedServer(cause)) {
            // 요청이 config-server에 닿지도 않았으므로 작업은 없다. 작업 상태 조회(대개 같은 이유로 실패한다)를
            // 기다리지 않고 바로 되돌린다 — 그러지 않으면 재조정이 돌 때까지 PROCESSING에 갇힌다.
            return revertUnregistered(requestId, username, serverName, expected, generation, cause);
        }
        JobResultResponseDTO job;
        try {
            job = jobClient.getResult(serverName, JobResults.KIND_PROVISION, requestId);
        } catch (Exception lookupFailure) {
            log.warn("생성 작업 등록 실패 후 작업 상태 조회도 실패 — PROCESSING 유지, 재조정에 맡김: requestId={}", requestId, lookupFailure);
            alarmService.alertNeedsAction("notification.admin.approval.register-unconfirmed",
                serverName, username, requestId, cause.getMessage());
            throw asRuntime(cause);
        }
        if (expected != null && job != null && !JobResults.PHASE_NONE.equals(job.phase())
                && !job.matchesApproval(requestId, username, expected, generation)) {
            return unconfirmedRegistration(requestId, username, serverName, cause);
        }
        if (job != null && (JobResults.isRunning(job.phase()) || JobResults.PHASE_SUCCESS.equals(job.phase())
                || JobResults.PHASE_UNKNOWN.equals(job.phase()) || JobResults.isDegraded(job)
                || (expected != null && JobResults.PHASE_FAIL.equals(job.phase())))) {
            // 구 Config에는 사용자 snapshot이 없다. 일반 승인에서 이미 실행 중인 작업만 기존 방식으로 이어받는다.
            boolean legacyRunning = expected == null && job.username() == null && job.approvalIdentity() == null
                    && JobResults.isRunning(job.phase()) && job.jobId() != null && job.jobId() > 0
                    && String.valueOf(requestId).equals(job.requestId()) && JobResults.KIND_PROVISION.equals(job.kind());
            if (legacyRunning || job.matchesApproval(requestId, username, expected, generation)) {
                log.warn("등록 응답 확인 후 기존 생성 작업을 이어받음: requestId={}, jobId={}, phase={}",
                        requestId, job.jobId(), job.phase());
                return job.jobId();
            }
            return unconfirmedRegistration(requestId, username, serverName, cause);
        }
        if (job != null && !JobResults.PHASE_NONE.equals(job.phase()) && !JobResults.PHASE_FAIL.equals(job.phase())) {
            return unconfirmedRegistration(requestId, username, serverName, cause);
        }
        return revertUnregistered(requestId, username, serverName, expected, generation, cause);
    }

    private Long unconfirmedRegistration(Long requestId, String username, String serverName, Exception cause) {
        alarmService.alertNeedsAction("notification.admin.approval.register-unconfirmed",
                serverName, username, requestId, "작업 번호, 승인 정보 또는 성공 UID/GID를 확인할 수 없습니다.");
        throw asRuntime(cause);
    }

    /** 등록된 작업이 없다 — 아직 아무것도 만들어지지 않았으므로 정리할 자원 없이 되돌린다. */
    private Long revertUnregistered(Long requestId, String username, String serverName, ProvisionApprovalIdentity expected,
                                    Long generation, Exception cause) {
        log.warn("[보상 트랜잭션] 생성 작업 등록 실패 → 상태 복구 시작: {}", username, cause);
        alarmService.alertNeedsAction("notification.admin.approval.register-failed",
                serverName, username, requestId, cause.getMessage());
        revertUnconfirmedAttempt(requestId, expected, generation);
        throw asRuntime(cause);
    }

    private static boolean isSameApproval(Request request, ProvisionApprovalIdentity expected, Long generation) {
        return Objects.equals(request.getPendingApprovalIdentity(), expected)
                && (expected == null || Objects.equals(request.getApprovalRetryAfterJobId(), generation));
    }

    /** 늦게 도착한 이전 등록 오류로 후속 세대를 PENDING으로 되돌리지 않는다. */
    private void revertUnconfirmedAttempt(Long requestId, ProvisionApprovalIdentity expected, Long generation) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                requestRepository.findByIdForUpdate(requestId)
                        .filter(r -> r.getStatus() == Status.PROCESSING && r.getJobId() == null)
                        .filter(r -> isSameApproval(r, expected, generation))
                        .ifPresent(Request::revertToPending));
    }

    private static RuntimeException asRuntime(Exception e) {
        return e instanceof RuntimeException re ? re : new BusinessException(ErrorCode.POD_CREATION_FAILED);
    }

    /**
     * 계정을 새로 만들 때 config-server에 보낼 expected_uid. 계정이 살아 있으면 계정 생성 자체를 건너뛰므로 필요 없다.
     * 이 사람이 예전에 받은 UID가 있으면(회수 후 재승인) 그 번호를 보낸다 — 원장에 계정이 남았으면 이 값과
     * 원장 UID가 같을 때만 이어받고, 없으면 NAS 홈 소유자가 이 값일 때 같은 UID로 다시 만든다.
     * 첫 승인이면 null이라 새 번호를 받는다.
     */
    private Long previousUbuntuUid(User user, String serverName) {
        if (user.hasUbuntuAccount(serverName)) {
            return null;
        }
        Long uid = user.ubuntuUidOn(serverName);
        Long gid = user.ubuntuGidOn(serverName);
        if (uid != null && gid != null && !uid.equals(gid)) {
            // 원장에는 번호만 남는다. UID로 기본 그룹을 추측하면 회수 전의 GID가 바뀐다.
            throw new BusinessException("기존 UID와 GID가 다른 계정입니다. 기본 그룹을 확인해 existingHome으로 승인해 주세요.",
                    ErrorCode.INVALID_INPUT_VALUE);
        }
        return uid;
    }

    /**
     * 등록해 둔 생성 작업이 성공했을 때 신청에 반영하고 안내 메일을 보낸다. 작업 결과 폴러가 호출한다.
     */
    public void completeApprovalJob(Long requestId, JobResultResponseDTO.Result made) {
        if (made == null || made.podName() == null) {
            // 작업은 성공했는데 만든 자원을 받지 못했다(결과 보관 기간이 지난 경우 등). 그대로 확정하면
            // 컨테이너 이름도 포트도 없는 신청이 승인 완료로 남으므로, 사람이 확인하도록 알리고 멈춘다.
            // 신청이 PROCESSING에 남아 폴러가 매 바퀴 다시 부르므로 알림은 작업마다 한 번만 보낸다.
            if (!alertDeduplicator.firstOccurrence("provision-missing-result:" + requestId + ":" + jobIdOf(requestId))) {
                return;
            }
            log.error("생성 작업 성공 결과에 자원 정보가 없어 신청에 반영하지 못함: requestId={}", requestId);
            alarmService.alertNeedsAction("notification.admin.approval.result-missing",
                serverNameOf(requestId), requestId);
            return;
        }

        ApprovalOutcome outcome = new TransactionTemplate(transactionManager).execute(status -> {
            Request req = requestRepository.findByIdForUpdate(requestId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
            if (req.getStatus() != Status.PROCESSING) {
                // 작업이 도는 동안 다른 관리자가 거절했을 수 있다. 덮어쓰지 않는다.
                log.warn("생성 작업 성공을 반영하려 했으나 상태가 변경됨 - requestId={}, 현재 상태={}",
                        requestId, req.getStatus());
                return ApprovalOutcome.SKIPPED;
            }
            User owner = userRepository.findByIdForUpdate(req.getUser().getUserId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));
            // 승인 대기 그룹은 이 작업이 발급한 gid 로 채운다. 채울 수 없으면 확정하지 않는다 — gid 없는 그룹을
            // 계정에 넣은 것으로 기록하면 이후 컨테이너 재생성·이동이 그 그룹을 빼고 만들어진다.
            String groupProblem = pendingGroupService.assignFromResult(req, made.groups());
            if (groupProblem != null) {
                status.setRollbackOnly();
                return new ApprovalOutcome(null, groupProblem);
            }
            if (!owner.hasUbuntuAccount(req.getServerName()) && made.uid() != null && made.gid() != null) {
                // 작업이 계정을 새로 만들었거나 원장에 남은 계정을 이어받은 경우다. 이미 기록이 있으면
                // 재사용 경로라 결과의 UID는 같은 값이다.
                owner.assignUbuntuAccount(req.getServerName(), made.uid(), made.gid());
            }
            req.assignPodInfo(made.podName(), made.node());
            req.completeApproval();
            // 작업이 성공했다는 건 이 신청이 요청한 그룹이 실제로 AD(계정 단위)에 반영됐다는 뜻이다.
            // request_groups는 "신청 시점에 고른 그룹"만 담당하고, 실제 계정 상태는 User.userGroups로
            // 옮겨 담는다 — 같은 계정의 다른 컨테이너에서도 이 그룹을 가진 것으로 보이게 하기 위함.
            for (RequestGroup rg : req.getRequestGroups()) {
                owner.addGroupIfAbsent(rg.getGroup());
            }
            if (made.ports() != null) {
                for (CreatePodResponseDTO.PortInfo port : made.ports()) {
                    podExternalPortRepository.save(PodExternalPort.builder()
                            .request(req)
                            .internalPort(port.internalPort())
                            .externalPort(port.externalPort())
                            .usagePurpose(port.usagePurpose())
                            .build());
                }
            }
            // 트랜잭션 종료 후 사용되는 모든 lazy 연관 초기화
            req.getUser().getEmail();
            req.getContainerImage().getImageName();
            req.getServerName();
            req.getRequestGroups().size();
            return new ApprovalOutcome(req, null);
        });

        if (outcome.groupProblem() != null) {
            // 신청은 PROCESSING 에 남고 폴러가 매 바퀴 다시 부르므로 알림은 작업마다 한 번만 보낸다.
            if (alertDeduplicator.firstOccurrence("provision-pending-group:" + requestId + ":" + jobIdOf(requestId))) {
                log.error("생성 작업 결과로 새 그룹의 gid 를 채우지 못해 신청에 반영하지 못함: requestId={}, {}",
                        requestId, outcome.groupProblem());
                alarmService.alertNeedsAction("notification.admin.approval.group-gid-missing",
                serverNameOf(requestId), requestId, outcome.groupProblem());
            }
            return;
        }
        Request savedRequest = outcome.saved();
        if (savedRequest == null) {
            return;
        }
        // 승인과 경고 부여가 겹쳐 작업이 도는 사이 이용 정지가 시작됐으면 새 컨테이너의 접속 포트는 열린 채로 만들어졌다.
        suspensionGuard.reblockAfterPortsCreated(savedRequest.getUser().getUserId());
        String sshPort = externalPortOf(made, "ssh");
        String jupyterPort = externalPortOf(made, "jupyter");
        if (!savedRequest.isTest()) {
            AfterCommit.run("컨테이너 배정 안내 메일, 요청 ID " + requestId,
                    () -> userGuideMailer.sendContainerCreatedEmail(savedRequest, sshPort, jupyterPort));
        }
        AfterCommit.run("생성 완료 알림, 요청 ID " + requestId,
                () -> requestChannelNotifier.sendContainerCreatedNotification(savedRequest, sshPort, jupyterPort));
    }

    /**
     * 등록해 둔 생성 작업이 실패했을 때 정리한다. 이번 작업이 만든 계정을 되돌리는 것은 config-server
     * 제어기가 이미 수행했으므로(노드를 모르거나 그 계정의 다른 컨테이너가 남아 있으면 보류), 여기서는
     * 신청 상태만 되돌리고 알린다.
     */
    public void failApprovalJob(Long requestId, JobResultResponseDTO result) {
        String serverName = serverNameOf(requestId);
        alarmService.alertNeedsAction("notification.admin.approval.job-failed",
                serverName, requestId, result.errorCode());
        revertToPendingIfStillProcessing(requestId, serverName, result);
    }

    /**
     * 결과 불명(UNKNOWN)인 작업을 알린다. 실행 여부 자체를 알 수 없는 상태라 되돌리지 않는다 —
     * 되돌리면 실제로는 만들어진 자원이 남은 채 신청만 PENDING이 되어, 재승인 때 중복 생성으로
     * 이어질 수 있다. 신청은 PROCESSING에 둔 채 관리자 점검 대상으로 남긴다.
     */
    public void reportUnknownApprovalJob(Long requestId, JobResultResponseDTO result) {
        alarmService.alertNeedsAction("notification.admin.approval.job-unknown",
                serverNameOf(requestId), requestId, result.errorCode());
    }

    /**
     * 제어기가 재시도로 해소하지 못하고 자원을 남긴 채 넘긴 작업(DEGRADED)을 알린다. 컨테이너·계정이 남아
     * 있으므로 되돌리지 않는다 — 되돌리면 재승인 때 컨테이너가 하나 더 만들어진다. 신청은 PROCESSING에 둔 채
     * 관리자가 원인을 확인하고 정리하도록 넘긴다.
     */
    public void reportDegradedApprovalJob(Long requestId, JobResultResponseDTO result) {
        alarmService.alertNeedsAction("notification.admin.approval.job-degraded",
                serverNameOf(requestId), requestId, result.jobId());
    }

    /**
     * 생성 작업은 성공했지만 그 결과를 신청에 반영하는 중(예: {@link #completeApprovalJob}) 예외가 났다 —
     * 대표적으로 회수됐다 돌아온 사용자가 다른 uid로 성공해 계정에 이미 배정된 uid와 충돌하는 경우
     * ({@code UBUNTU_ACCOUNT_ALREADY_ASSIGNED}). 원인이 해소되지 않는 한 폴러가 매 바퀴 같은 예외를
     * 되풀이하므로, 신청 상태는 건드리지 않고(원인을 모르는 채 되돌리면 이미 만들어진 자원과 어긋난다)
     * 작업마다 한 번만 관리자에게 알린다. {@code JobResultPoller#onApplyFailed}가 호출한다.
     */
    public void reportApplyFailure(Long requestId, String detail) {
        alarmService.alertNeedsAction("notification.admin.approval.apply-failed",
                serverNameOf(requestId), requestId, detail);
    }

    /** 알림 중복 키용 현재 작업 번호. 같은 신청이라도 새 작업이면 새 사건으로 다시 알린다. */
    private Long jobIdOf(Long requestId) {
        return requestRepository.findById(requestId).map(Request::getJobId).orElse(null);
    }

    /** 알림을 관리자가 실제로 보는 farm/lab 채널로 보내기 위한 서버 구분. 조회 실패는 알림 실패로 번지지 않게 삼킨다. */
    private String serverNameOf(Long requestId) {
        try {
            return new TransactionTemplate(transactionManager).execute(status ->
                    requestRepository.findById(requestId)
                            .map(Request::getServerName)
                            .orElse(null));
        } catch (Exception e) {
            log.warn("서버 구분 조회 실패: requestId={}", requestId, e);
            return null;
        }
    }

    /** 작업 결과의 포트 목록에서 usage_purpose가 일치하는 첫 외부 포트(문자열). 없으면 "". */
    private String externalPortOf(JobResultResponseDTO.Result made, String purpose) {
        if (made.ports() == null) {
            return "";
        }
        return made.ports().stream()
                .filter(p -> purpose.equalsIgnoreCase(p.usagePurpose()))
                .map(p -> String.valueOf(p.externalPort()))
                .findFirst().orElse("");
    }

    /**
     * 신청을 거절한다. 거절은 상태만 DENIED로 바꾸고 인프라 자원을 회수하지 않으므로, 자원이 생길 수 있는
     * 상태에서는 막는다. 사용 중인(FULFILLED) 컨테이너는 컨테이너 회수로 끝낸다.
     *
     * <p>PROCESSING은 생성 작업이 끝난 뒤(실패·결과 불명·관리자 이관·작업 없음)에만 거절한다. 도는 중이거나
     * 성공을 아직 반영하지 않았으면 거절하는 순간 그 작업이 만든 컨테이너를 어떤 신청도 가리키지 않게 된다.
     * 성공했지만 결과가 사라져 반영하지 못한 신청은 갇혀 있으므로 거절을 허용한다.
     */
    public SaveRequestResponseDTO rejectRequest(RejectRequestDTO dto) {
        return rejectRequest(dto, false);
    }

    public void failPendingTestPod(Long requestId, String reason) {
        rejectRequest(new RejectRequestDTO(requestId, reason), true);
    }

    private SaveRequestResponseDTO rejectRequest(RejectRequestDTO dto, boolean automaticTestFailure) {
        Long requestId = dto.requestId();
        Status current = new TransactionTemplate(transactionManager).execute(status ->
                requestRepository.findById(requestId)
                        .map(Request::getStatus)
                        .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND)));
        if (!automaticTestFailure && current == Status.PROCESSING) {
            ensureProvisionJobFinished(requestId);
        }

        Rejection rejection = new TransactionTemplate(transactionManager).execute(status -> {
            // 행 잠금 + 상태 재확인: 위 조회 뒤에 폴러가 승인을 확정했다면 FULFILLED가 되어 여기서 막힌다.
            Request request = requestRepository.findByIdForUpdate(requestId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
            if (automaticTestFailure && (!request.isTest() || request.getStatus() != Status.PENDING)) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST_STATUS);
            }
            if (request.getStatus() != Status.PENDING && request.getStatus() != Status.PROCESSING) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST_STATUS);
            }
            request.reject(dto.adminComment());
            // 이 신청이 승인 대기 그룹을 고른 마지막 신청이었다면 그 그룹도 지운다 — 인프라에는 아직 없다.
            pendingGroupService.deleteAbandoned(request);
            // 응답은 트랜잭션 안에서 만든다(승인과 같은 이유). 메일이 쓰는 사용자·서버 정보도 이때 읽힌다.
            return new Rejection(request, SaveRequestResponseDTO.fromEntity(request));
        });
        Request rejected = rejection.request();
        AfterCommit.run("거절 안내 메일·신청서 채널 알림, 요청 ID " + requestId, () -> {
            if (automaticTestFailure) {
                requestChannelNotifier.sendTestPodFailedNotification(rejected, dto.adminComment());
            } else {
                requestChannelNotifier.sendRequestRejectedNotification(rejected, dto.adminComment());
            }
            if (!rejected.isTest()) {
                userGuideMailer.sendRequestRejectedEmail(rejected, dto.adminComment());
            }
        });
        return rejection.response();
    }

    /** 생성 작업이 아직 돌거나 성공 결과를 반영하기 전이면 거절을 막는다. 작업 상태를 모르면 막는다. */
    private void ensureProvisionJobFinished(Long requestId) {
        Request request = new TransactionTemplate(transactionManager).execute(status ->
                requestRepository.findById(requestId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND)));
        if (JobResults.awaitingRegistration(request.getJobId(), request.getUpdatedAt())) {
            throw new BusinessException(ErrorCode.PROVISION_JOB_IN_PROGRESS);
        }
        JobResultResponseDTO job = jobClient.getResult(request.getServerName(), JobResults.KIND_PROVISION, requestId);
        if (JobResults.isFromOtherJob(request.getJobId(), job)) {
            // 이번 승인의 작업이 아직 보이지 않는다(이전 작업 결과가 보임).
            throw new BusinessException(ErrorCode.PROVISION_JOB_IN_PROGRESS);
        }
        boolean running = JobResults.isRunning(job.phase());
        boolean successPending = JobResults.PHASE_SUCCESS.equals(job.phase())
                && job.result() != null && job.result().podName() != null;
        if (running || successPending) {
            throw new BusinessException(ErrorCode.PROVISION_JOB_IN_PROGRESS);
        }
    }

    // ── 보상 트랜잭션 헬퍼 ─────────────────────────────────────────────

    // 승인이 실패한 신청을 PENDING으로 되돌린다. 실패는 두 경우로 갈린다. ① 그 사이 다른 관리자가
    // 거절해 상태가 이미 DENIED 등으로 바뀐 경우(건드리지 않는다) ② 여전히 PROCESSING인 채 실패한 경우.
    // 상태 확인 없이 덮어쓰면 ①에서 다른 관리자의 거절 결정을 지우고, ②를 그대로 두면 신청이 재승인도
    // 거절도 못 하는 PROCESSING에 갇힌다. 그래서 락 + 상태 재확인을 거친다. 작업 등록 실패, 작업 실패
    // (작업 결과 폴러), 작업 없이 오래 멈춘 신청(RequestSchedulerService 재조정)에서 쓴다.
    @Transactional
    public void recordTestRetryReasonIfPending(Long requestId, String reason) {
        requestRepository.findByIdForUpdate(requestId).ifPresent(request -> request.recordTestRetryReason(reason));
    }

    public void revertToPendingIfStillProcessing(Long requestId, String serverName) {
        revertToPendingIfStillProcessing(requestId, serverName, null);
    }

    private void revertToPendingIfStillProcessing(Long requestId, String serverName, JobResultResponseDTO failedJob) {
        try {
            new TransactionTemplate(transactionManager).execute(status -> {
                requestRepository.findByIdForUpdate(requestId)
                        .filter(req -> req.getStatus() == Status.PROCESSING)
                        .filter(req -> !JobResults.isFromOtherJob(req.getJobId(), failedJob))
                        .ifPresent(req -> {
                            if (failedJob != null && req.getPendingApprovalIdentity() != null) {
                                if (!Boolean.TRUE.equals(failedJob.approvalRetrySafe())
                                        || !failedJob.matchesApproval(requestId, req.getUbuntuUsername(), req.getPendingApprovalIdentity(),
                                                req.getApprovalRetryAfterJobId())) return;
                                req.revertToPending();
                                req.rememberRetryableApproval(failedJob.jobId());
                            } else {
                                req.revertToPending();
                            }
                            if (failedJob != null) {
                                req.recordTestRetryReason(TestPodFailureReason.fromJob(failedJob.errorCode()));
                            }
                        });
                return null;
            });
        } catch (Exception e) {
            log.error("[보상 트랜잭션 실패] 요청 상태 복구 실패 — 수동 확인 필요: requestId={}", requestId, e);
            alarmService.alertNeedsAction("notification.admin.approval.revert-failed",
                serverName, requestId);
        }
    }
}
