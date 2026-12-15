package DGU_AI_LAB.admin_be.domain.requests.service;

import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import DGU_AI_LAB.admin_be.domain.pod.repository.PodExternalPortRepository;
import DGU_AI_LAB.admin_be.domain.portRequests.repository.PortRequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.ChangeRequestResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.PodExternalPortResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.PortMappingDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.ResourceUsageDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.SaveRequestResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.RequestGroup;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.ChangeRequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestGroupRepository;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserGroupRepository;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RequestQueryService {

    private record UserServerKey(Long userId, String serverName) {
        private UserServerKey {
            serverName = serverName == null ? "FARM" : serverName.toUpperCase(java.util.Locale.ROOT);
        }
    }

    private final RequestRepository requestRepository;
    private final ChangeRequestRepository changeRequestRepository;
    private final UserRepository userRepository;
    private final PortRequestRepository portRequestRepository;
    private final PodExternalPortRepository podExternalPortRepository;
    private final RequestGroupRepository requestGroupRepository;
    private final UserGroupRepository userGroupRepository;

    /** 내 신청 목록 */
    public List<SaveRequestResponseDTO> getRequestsByUserId(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return toResponseDTOs(requestRepository.findAllByUser_UserId(userId));
    }

    /** 목록 단위 배치 로딩으로 N+1 방지: 포트·신청 그룹·계정 그룹을 IN절 1회씩 조회 */
    List<SaveRequestResponseDTO> toResponseDTOs(List<Request> requests) {
        if (requests.isEmpty()) return List.of();

        List<Long> ids = requests.stream().map(Request::getRequestId).toList();

        Map<Long, List<PortMappingDTO>> portMappingsByRequest =
                portRequestRepository.findByRequestRequestIdIn(ids).stream()
                        .collect(Collectors.groupingBy(
                                pr -> pr.getRequest().getRequestId(),
                                Collectors.mapping(PortMappingDTO::fromEntity, Collectors.toList())
                        ));

        Map<Long, List<PodExternalPortResponseDTO>> podPortsByRequest =
                podExternalPortRepository.findByRequestRequestIdIn(ids).stream()
                        .collect(Collectors.groupingBy(
                                pep -> pep.getRequest().getRequestId(),
                                Collectors.mapping(PodExternalPortResponseDTO::fromEntity, Collectors.toList())
                        ));

        Map<Long, List<Group>> groupsByRequest =
                requestGroupRepository.findAllWithGroupByRequestIds(ids).stream()
                        .collect(Collectors.groupingBy(
                                rg -> rg.getRequest().getRequestId(),
                                Collectors.mapping(RequestGroup::getGroup, Collectors.toList())
                        ));

        List<Long> userIds = requests.stream()
                .map(Request::getUser)
                .filter(Objects::nonNull)
                .map(User::getUserId)
                .distinct()
                .toList();

        Map<UserServerKey, List<Long>> gidsByUserAndServer =
                userGroupRepository.findAllWithGroupByUserIds(userIds).stream()
                        .collect(Collectors.groupingBy(
                                ug -> new UserServerKey(ug.getUser().getUserId(), ug.getGroup().getServerName()),
                                Collectors.mapping(ug -> ug.getGroup().getUbuntuGid(), Collectors.toList())
                        ));

        return requests.stream()
                .map(r -> SaveRequestResponseDTO.fromEntityWithPorts(
                        r,
                        portMappingsByRequest.getOrDefault(r.getRequestId(), List.of()),
                        podPortsByRequest.getOrDefault(r.getRequestId(), List.of()),
                        groupsByRequest.getOrDefault(r.getRequestId(), List.of()),
                        r.getUser() == null ? List.of() : gidsByUserAndServer.getOrDefault(
                                new UserServerKey(r.getUser().getUserId(), r.getServerName()), List.of())
                ))
                .toList();
    }

    /** 승인 완료 자원 사용량 (마이그레이션 중에도 자원을 점유하므로 MIGRATING 포함) */
    public List<ResourceUsageDTO> getAllFulfilledResourceUsage() {
        return requestRepository.findAllByStatusIn(Status.activeStatuses()).stream()
                .map(ResourceUsageDTO::fromEntity)
                .toList();
    }

    /** 내 신청 목록 중 승인 완료(FULFILLED) 또는 마이그레이션 중(MIGRATING)인 것만 조회 */
    public List<SaveRequestResponseDTO> getApprovedRequestsByUserId(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return toResponseDTOs(requestRepository.findAllByUser_UserIdAndStatusIn(userId, Status.activeStatuses()));
    }

    /** 내 변경 요청 목록 조회 */
    public List<ChangeRequestResponseDTO> getMyChangeRequests(Long userId) {
        if (!userRepository.existsById(userId)) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return changeRequestRepository.findAllByRequestedBy_UserIdAndStatusNot(userId, Status.DELETED).stream()
                .map(ChangeRequestResponseDTO::fromEntity)
                .toList();
    }

    /** 내 변경 요청 하나. 남의 요청은 있는지조차 알리지 않는다(404). */
    public ChangeRequestResponseDTO getMyChangeRequest(Long userId, Long changeRequestId) {
        return changeRequestRepository.findByChangeRequestIdAndRequestedBy_UserIdAndStatusNot(changeRequestId, userId, Status.DELETED)
                .map(ChangeRequestResponseDTO::fromEntity)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
    }

}
