package DGU_AI_LAB.admin_be.domain.groups.service;

import DGU_AI_LAB.admin_be.domain.alarm.dto.ChangeRequestDecision;
import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.alarm.service.RequestChannelNotifier;
import DGU_AI_LAB.admin_be.domain.alarm.service.UserGuideMailer;
import DGU_AI_LAB.admin_be.domain.groups.dto.response.GroupOperationResponseDTO;
import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import DGU_AI_LAB.admin_be.domain.groups.entity.GroupOperation;
import DGU_AI_LAB.admin_be.domain.groups.entity.GroupOperationKind;
import DGU_AI_LAB.admin_be.domain.groups.entity.GroupOperationStatus;
import DGU_AI_LAB.admin_be.domain.groups.repository.GroupOperationRepository;
import DGU_AI_LAB.admin_be.domain.groups.repository.GroupRepository;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.GroupChangeRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.ChangeRequest;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.requests.repository.ChangeRequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.error.exception.EntityNotFoundException;
import DGU_AI_LAB.admin_be.global.util.AfterCommit;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 공용 그룹 작업(멤버 추가·제거)의 진행을 맡는다: 등록 → config-server 작업 → 결과 반영.
 *
 * <p>그룹 생성 버튼은 DB 에 승인 대기 그룹만 만든다({@link GroupService#createGroup}). 이후 컨테이너 신규 신청은
 * 컨테이너 생성 작업이, 기존 사용자의 그룹 추가 변경 요청은 이 서비스의 ADD 작업이 인프라 그룹을 만든다.
 * CREATE 결과를 반영하는 코드는 이 변경 전에 등록돼 아직 도는 작업을 끝까지 반영하려고 남겨 둔다.
 *
 * <p>그룹은 AD·계정 원장·떠 있는 컨테이너에 걸쳐 있다. 요청을 받으면 작업으로 등록만 하고 돌아오고,
 * 결과는 GroupOperationJobPoller 가 {@link #complete}·{@link #fail}로 반영한다. DB(groups·user_groups)는 작업이
 * 성공한 뒤에만 바꾼다 — 먼저 바꾸면 화면에는 반영됐다고 나오는데 실제 권한은 그대로다.
 *
 * <p>작업 등록은 트랜잭션 안에서 한다. PROCESSING 이 보이는 시점에는 그 작업이 이미 등록돼 있어, 폴러가 등록 전의
 * 작업을 "기록 없음"으로 읽어 실패로 닫지 않는다. 등록이 실패하면 아무것도 남지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GroupOperationService {

    /** 작업은 성공했는데 DB 에 반영할 수 없을 때 남기는 오류 코드. config-server 의 error_code 와 같은 칸에 들어간다. */
    static final String ERROR_GID_MISSING = "GID_MISSING";
    static final String ERROR_DUPLICATE_GROUP = "DUPLICATE_GROUP";
    static final String ERROR_ACCOUNT_CHANGED = "ACCOUNT_CHANGED";
    private static final int ERROR_CODE_MAX_LENGTH = 64;

    private final GroupOperationRepository operationRepository;
    private final GroupRepository groupRepository;
    private final UserRepository userRepository;
    private final RequestRepository requestRepository;
    private final ChangeRequestRepository changeRequestRepository;
    private final JobClient jobClient;
    private final AlarmService alarmService;
    private final RequestChannelNotifier requestChannelNotifier;
    private final UserGuideMailer userGuideMailer;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;
    private final GroupMembershipPolicy groupMembershipPolicy;

    /** 작업이 끝난 뒤(트랜잭션 밖에서) 보낼 안내. */
    private record AddedNotice(ChangeRequest changeRequest, List<String> groupNames, ChangeRequestDecision decision) {}

    private record FailureNotice(Long changeRequestId, String serverName, String username) {}

    /**
     * 공유 그룹 추가 변경 요청을 승인해 작업으로 등록하고, 변경 요청을 반영 중(PROCESSING)으로 둔다.
     * 호출자의 트랜잭션 안에서 불러야 한다 — 변경 요청과 원본 신청을 잠그고 검증한 그 트랜잭션이다.
     */
    public void startAdd(ChangeRequest changeRequest, Request originalRequest, User admin, String adminComment) {
        String serverName = originalRequest.getServerName();
        Set<Group> groups = groupsOf(changeRequest);
        // 접수 뒤에 다른 변경 요청이 먼저 승인됐을 수 있어 승인 때 한도를 다시 확인한다.
        groupMembershipPolicy.requireRoomFor(originalRequest.getUser(), groups);
        Set<Long> currentIds = originalRequest.getUser().getUserGroups().stream()
                .filter(userGroup -> serverName.equalsIgnoreCase(userGroup.getGroup().getServerName()))
                .map(userGroup -> userGroup.getGroup().getGroupId())
                .collect(java.util.stream.Collectors.toSet());
        List<Group> additions = groups.stream().filter(group -> !currentIds.contains(group.getGroupId())).toList();
        if (additions.isEmpty()) {
            throw new BusinessException("새로 추가할 공유 그룹이 없습니다.", ErrorCode.INVALID_INPUT_VALUE);
        }
        List<Group> pending = additions.stream().filter(Group::isPending).toList();
        if (pending.size() > 1 || (!pending.isEmpty() && additions.size() > 1)) {
            throw new BusinessException("새 공유 그룹은 다른 그룹과 나누어 하나씩 요청해 주세요.", ErrorCode.INVALID_INPUT_VALUE);
        }
        Group pendingGroup = pending.isEmpty() ? null : pending.get(0);
        if (pendingGroup != null && operationRepository.existsByKindAndGroup_GroupIdAndStatus(
                GroupOperationKind.ADD, pendingGroup.getGroupId(), GroupOperationStatus.PROCESSING)) {
            throw new BusinessException(ErrorCode.PENDING_GROUP_IN_PROGRESS);
        }
        List<String> groupNames = groups.stream().map(Group::getGroupName).toList();
        GroupOperation operation = operationRepository.save(GroupOperation.add(
                changeRequest, originalRequest.getUser(), originalRequest.getUbuntuUsername(), admin, pendingGroup));
        GroupChangeRegisterRequestDTO body = pending.isEmpty()
                ? GroupChangeRegisterRequestDTO.add(operation.getGroupOperationId(), originalRequest.getUbuntuUsername(),
                        additions.stream().map(Group::getGroupName).toList())
                : GroupChangeRegisterRequestDTO.create(operation.getGroupOperationId(), originalRequest.getUbuntuUsername(),
                        pending.get(0).getGroupName(), List.of(originalRequest.getUbuntuUsername()));
        operation.registered(jobClient.registerGroupChange(serverName, body));
        changeRequest.startProcessing(admin, adminComment);
        log.info("[groupOperation] operationId={} 그룹 추가 등록: changeRequestId={}, groups={}",
                operation.getGroupOperationId(), changeRequest.getChangeRequestId(), groupNames);
    }

    /**
     * 계정을 공용 그룹에서 빼는 작업을 등록한다. 리눅스 계정명을 정한 적이 없는 사용자는 AD 에 반영된 멤버십이
     * 없으므로 작업 없이 DB 만 정리한다. 그 그룹과 공유된 폴더와 파일은 건드리지 않는다.
     */
    public GroupOperationResponseDTO requestRemove(Long userId, Long groupId, Long adminId) {
        GroupOperationResponseDTO response = inTransaction(() -> {
            User user = userRepository.findByIdForUpdate(userId)
                    .orElseThrow(() -> new EntityNotFoundException(ErrorCode.USER_NOT_FOUND));
            Group group = groupRepository.findById(groupId)
                    .orElseThrow(() -> new EntityNotFoundException(ErrorCode.GROUP_NOT_FOUND));
            if (!user.hasUbuntuAccount(group.getServerName())) {
                removeFromDb(user, groupId);
                return GroupOperationResponseDTO.appliedWithoutJob(GroupOperationKind.REMOVE.name(), group.getGroupName());
            }
            if (operationRepository.existsByKindAndUser_UserIdAndGroup_GroupIdAndStatus(
                    GroupOperationKind.REMOVE, userId, groupId, GroupOperationStatus.PROCESSING)) {
                throw new BusinessException(ErrorCode.GROUP_OPERATION_IN_PROGRESS);
            }
            GroupOperation operation = operationRepository.save(
                    GroupOperation.remove(user, group, userRepository.getReferenceById(adminId)));
            operation.registered(jobClient.registerGroupChange(group.getServerName(), GroupChangeRegisterRequestDTO.remove(
                    operation.getGroupOperationId(), user.ubuntuUsernameOn(group.getServerName()), group.getGroupName())));
            return GroupOperationResponseDTO.of(operation, null);
        });
        log.info("[groupOperation] operationId={} 그룹 제거 요청: userId={}, groupId={}, status={}",
                response.operationId(), userId, groupId, response.status());
        return response;
    }

    /** 작업이 성공했다. 결과를 DB 에 반영한다. 이미 끝난 작업이면 아무것도 하지 않는다. */
    public void complete(Long operationId, JobResultResponseDTO.Result result) {
        AddedNotice notice = inTransaction(() -> {
            GroupOperation operation = lock(operationId);
            if (!operation.isProcessing()) {
                return null;
            }
            return switch (operation.getKind()) {
                case CREATE -> {
                    applyCreate(operation, result);
                    yield null;
                }
                case ADD -> applyAdd(operation, result);
                case REMOVE -> {
                    removeFromDb(lockUser(operation.getUser().getUserId()), operation.getGroup().getGroupId());
                    operation.markApplied();
                    yield null;
                }
            };
        });
        log.info("[groupOperation] operationId={} 작업 성공 반영", operationId);
        if (notice != null) {
            notifyAdded(notice);
        }
    }

    /**
     * 작업이 성공하지 못했다(실패·결과 불명·기록 없음). 이미 맞춰진 조각은 그대로 남지만 같은 요청을 다시 내면
     * 이어서 끝나므로, 그룹 추가는 변경 요청을 승인 대기로 되돌려 다시 승인하거나 거절할 수 있게 한다.
     *
     * <p>되돌린 변경 요청을 거절해도 AD 에 먼저 들어간 멤버십은 빠지지 않는다. 자동으로 빼지 않는 이유는 요청한
     * 그룹에 신청 전부터 속해 있던 그룹이 섞일 수 있어서다 — 일괄 제거하면 기존 소속까지 끊긴다. 그래서 알림에
     * 그 사실을 적어 관리자가 그룹 제거로 정리하게 한다.
     */
    public void fail(Long operationId, String errorCode) {
        FailureNotice notice = inTransaction(() -> {
            GroupOperation operation = lock(operationId);
            if (!operation.isProcessing()) {
                return null;
            }
            operation.markFailed(truncate(errorCode));
            if (operation.getKind() != GroupOperationKind.ADD) {
                return null;
            }
            return returnChangeRequestToPending(operation);
        });
        log.error("[groupOperation] operationId={} 작업 실패: error={}", operationId, errorCode);
        if (notice != null) {
            notifyAddFailed(notice, errorCode);
        }
    }

    /** 작업의 진행 상태. 요청한 사람·그룹이 바뀌는 계정의 주인·관리자만 볼 수 있다. */
    public GroupOperationResponseDTO get(Long operationId, Long viewerId, boolean viewerIsAdmin) {
        return inTransaction(() -> {
            GroupOperation operation = operationRepository.findById(operationId)
                    .orElseThrow(() -> new EntityNotFoundException(ErrorCode.GROUP_OPERATION_NOT_FOUND));
            boolean involved = Objects.equals(operation.getUser().getUserId(), viewerId)
                    || Objects.equals(operation.getRequestedBy().getUserId(), viewerId);
            if (!viewerIsAdmin && !involved) {
                // 남의 작업은 있는지조차 알리지 않는다.
                throw new EntityNotFoundException(ErrorCode.GROUP_OPERATION_NOT_FOUND);
            }
            Group created = operation.getKind() == GroupOperationKind.CREATE
                    && operation.getStatus() == GroupOperationStatus.APPLIED
                    ? groupRepository.findByServerNameAndGroupName(operation.getServerName(), operation.getGroupName()).orElse(null)
                    : null;
            return GroupOperationResponseDTO.of(operation, created);
        });
    }

    private void applyCreate(GroupOperation operation, JobResultResponseDTO.Result result) {
        Long gid = result == null ? null : result.gid();
        if (gid == null || gid <= 0) {
            log.error("[groupOperation] operationId={} 그룹은 만들어졌으나 결과에 gid 가 없음 — 같은 이름으로 다시 만들면 이어진다",
                    operation.getGroupOperationId());
            operation.markFailed(ERROR_GID_MISSING);
            return;
        }
        if (groupRepository.existsByServerNameAndGroupName(operation.getServerName(), operation.getGroupName())
                || groupRepository.existsByServerNameAndUbuntuGid(operation.getServerName(), gid)) {
            // 같은 이름을 동시에 만든 다른 요청이 먼저 저장했다. 인프라의 그룹은 그 요청의 것과 같은 하나다.
            operation.markFailed(ERROR_DUPLICATE_GROUP);
            return;
        }
        groupRepository.save(new Group(operation.getServerName(), operation.getGroupName(), gid));
        operation.markApplied();
    }

    private AddedNotice applyAdd(GroupOperation operation, JobResultResponseDTO.Result result) {
        ChangeRequest changeRequest = lockChangeRequest(operation);
        User owner = lockUser(operation.getUser().getUserId());
        if (!Objects.equals(owner.ubuntuUsernameOn(operation.getServerName()), operation.getUbuntuUsername())) {
            // 작업이 도는 사이 계정이 회수됐다. 그룹은 사라진 계정에 더해진 것이라 기록하지 않는다.
            operation.markFailed(ERROR_ACCOUNT_CHANGED);
            changeRequest.returnToPending();
            return null;
        }
        // 계정(User) 단위로 누적한다 — 같은 계정의 다른 컨테이너에도 이 그룹이 반영된 것으로 보여야 한다.
        Set<Group> groups = groupsOf(changeRequest);
        List<Group> pending = groups.stream().filter(Group::isPending).toList();
        if (!pending.isEmpty()) {
            Long gid = result == null ? null : result.gid();
            if (pending.size() != 1 || gid == null || gid <= 0
                    || groupRepository.findByServerNameAndUbuntuGid(operation.getServerName(), gid)
                            .filter(other -> !other.getGroupId().equals(pending.get(0).getGroupId())).isPresent()) {
                operation.markFailed(gid == null || gid <= 0 ? ERROR_GID_MISSING : ERROR_DUPLICATE_GROUP);
                changeRequest.returnToPending();
                return null;
            }
            pending.get(0).assignGid(gid);
        }
        groups.forEach(owner::addGroupIfAbsent);
        changeRequest.completeProcessing();
        operation.markApplied();
        // 트랜잭션 종료 후(안내 발송 시점) 사용되는 지연 로딩 필드를 미리 초기화
        changeRequest.getRequestedBy().getEmail();
        return new AddedNotice(changeRequest, groups.stream().map(Group::getGroupName).sorted().toList(),
                ChangeRequestDecision.of(changeRequest));
    }

    private FailureNotice returnChangeRequestToPending(GroupOperation operation) {
        ChangeRequest changeRequest = lockChangeRequest(operation);
        if (changeRequest.getStatus() != Status.PROCESSING) {
            return null;
        }
        changeRequest.returnToPending();
        return new FailureNotice(changeRequest.getChangeRequestId(),
                changeRequest.getRequest().getServerName(), operation.getUbuntuUsername());
    }

    private void removeFromDb(User user, Long groupId) {
        user.removeGroup(groupId);
        // 다시 만들 수 있는 컨테이너만 본다. 대기 중인 신청은 아직 승인 판단 전이라 그대로 둔다.
        for (Request request : requestRepository.findAllByUser_UserIdAndStatusIn(user.getUserId(), Status.activeStatuses())) {
            request.removeGroup(groupId);
        }
    }

    /** 변경 요청 뒤 계정이 속할 그룹들(new_value 의 DB 그룹 ID 목록). */
    private Set<Group> groupsOf(ChangeRequest changeRequest) {
        Set<Long> groupIds;
        try {
            groupIds = objectMapper.readValue(changeRequest.getNewValue(),
                    objectMapper.getTypeFactory().constructCollectionType(Set.class, Long.class));
        } catch (JsonProcessingException e) {
            log.error("Failed to parse change request value: {}", e.getMessage());
            throw new BusinessException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        Set<Group> groups = Set.copyOf(groupRepository.findAllByIdForUpdate(groupIds));
        if (groups.size() != groupIds.size()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }
        String serverName = changeRequest.getRequest().getServerName();
        if (serverName == null || groups.stream().anyMatch(group -> !serverName.equalsIgnoreCase(group.getServerName()))) {
            throw new BusinessException("대상 서버와 공유 그룹의 클러스터가 일치하지 않습니다.", ErrorCode.INVALID_INPUT_VALUE);
        }
        return groups;
    }

    private void notifyAdded(AddedNotice notice) {
        ChangeRequest changeRequest = notice.changeRequest();
        AfterCommit.run("그룹 추가 승인 안내 메일·채널 알림, changeRequestId " + changeRequest.getChangeRequestId(), () -> {
            requestChannelNotifier.sendChangeRequestDecidedNotification(notice.decision());
            userGuideMailer.sendGroupAddedEmail(changeRequest, changeRequest.getAdminComment(), notice.groupNames());
        });
    }

    private void notifyAddFailed(FailureNotice notice, String errorCode) {
        alarmService.alertNeedsAction("notification.admin.group.add-failed",
                notice.serverName(), notice.changeRequestId(), notice.username(), errorCode);
    }

    private GroupOperation lock(Long operationId) {
        return operationRepository.findByIdForUpdate(operationId)
                .orElseThrow(() -> new EntityNotFoundException(ErrorCode.GROUP_OPERATION_NOT_FOUND));
    }

    private ChangeRequest lockChangeRequest(GroupOperation operation) {
        return changeRequestRepository.findByIdForUpdate(operation.getChangeRequest().getChangeRequestId())
                .orElseThrow(() -> new EntityNotFoundException(ErrorCode.RESOURCE_NOT_FOUND));
    }

    private User lockUser(Long userId) {
        return userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new EntityNotFoundException(ErrorCode.USER_NOT_FOUND));
    }

    private static String truncate(String errorCode) {
        return errorCode != null && errorCode.length() > ERROR_CODE_MAX_LENGTH
                ? errorCode.substring(0, ERROR_CODE_MAX_LENGTH) : errorCode;
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }
}
