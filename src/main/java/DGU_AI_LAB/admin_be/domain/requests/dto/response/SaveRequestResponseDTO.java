package DGU_AI_LAB.admin_be.domain.requests.dto.response;

import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.time.LocalDateTime;
import java.util.List;
import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import DGU_AI_LAB.admin_be.domain.requests.entity.RequestGroup;
import java.util.Comparator;

@Schema(description = "서버 신청 상세 응답 DTO")
@Builder
public record SaveRequestResponseDTO(
        @Schema(description = "서버 신청 고유 ID", example = "42")
        Long requestId,
        @Schema(description = "관리자가 생성한 테스트 Pod 신청")
        boolean test,
        @Schema(description = "리소스 그룹 ID", example = "1")
        Integer resourceGroupId,
        @Schema(description = "리소스 그룹 정보")
        AdminResourceGroupInfo resourceGroup,
        @Schema(description = "신청자 정보")
        AdminUserInfo user,
        @Schema(description = "컨테이너 이미지 ID", example = "1")
        Long imageId,
        @Schema(description = "컨테이너 이미지 이름", example = "cuda")
        String imageName,
        @Schema(description = "컨테이너 이미지 버전", example = "11.8")
        String imageVersion,
        @Schema(description = "Ubuntu 사용자명", example = "test2014")
        String ubuntuUsername,
        @Schema(description = "Ubuntu UID", example = "2001", nullable = true)
        Long ubuntuUid,
        @Schema(description = "Ubuntu primary GID", example = "2001", nullable = true)
        Long ubuntuGid,
        @Schema(description = "신청 대상 클러스터 계정에 이미 들어가 있는 공용 그룹 GID(이 신청이 고른 그룹이 아니다)", example = "[1005, 1006]")
        List<Long> ubuntuGids,
        @Schema(description = "이 신청이 고른 공유 그룹. 새 그룹(pending)은 승인되면 만들어진다")
        List<RequestedGroupDTO> requestedGroups,
        @Schema(description = "사용 목적", example = "딥러닝 모델 학습")
        String usagePurpose,
        @Schema(description = "폼 응답 (JSON)", example = "{\"question\": \"answer\"}")
        @JsonRawValue String formAnswers,
        @Schema(description = "서버 만료 일시", example = "2026-03-02T06:17:29")
        LocalDateTime expiresAt,
        @Schema(description = "처리 상태", example = "PENDING", allowableValues = {"PENDING", "FULFILLED", "DENIED", "MODIFICATION_REQUESTED", "MODIFICATION_APPROVED", "MODIFICATION_REJECTED"})
        Status status,
        @Schema(description = "컨테이너가 올라간 노드. 아직 배정 전이거나 정리된 신청이면 null", example = "farm1", nullable = true)
        String nodeName,
        @Schema(description = "승인 일시", example = "2026-03-02T15:36:29", nullable = true)
        LocalDateTime approvedAt,
        @Schema(description = "관리자 코멘트", example = "사용 목적에 따라 리소스를 할당함", nullable = true)
        String comment,
        @Schema(description = "포트 매핑 목록")
        List<PortMappingDTO> portMappings,
        @Schema(description = "Pod 외부 포트 목록")
        @JsonProperty("pod_external_ports")
        List<PodExternalPortResponseDTO> podExternalPorts,
        @Schema(description = "신청 생성 일시", example = "2026-03-02T15:36:29")
        LocalDateTime createdAt,
        @Schema(description = "신청 수정 일시", example = "2026-03-02T15:36:29")
        LocalDateTime updatedAt
) {
    @Schema(description = "리소스 그룹 정보")
    @Builder
    public record AdminResourceGroupInfo(
            @Schema(description = "리소스 그룹 ID", example = "1")
            Integer rsgroupId,
            @Schema(description = "리소스 그룹명", example = "RTX 4090 Cluster")
            String resourceGroupName,
            @Schema(description = "리소스 그룹 설명", example = "High-performance GPU cluster with RTX 4090 cards")
            String description,
            @Schema(description = "서버명", example = "LAB")
            String serverName
    ) {
        public static AdminResourceGroupInfo fromEntity(ResourceGroup resourceGroup, String requestClusterId) {
            return AdminResourceGroupInfo.builder()
                    .rsgroupId(resourceGroup.getRsgroupId())
                    .resourceGroupName(resourceGroup.getResourceGroupName())
                    .description(resourceGroup.getDescription())
                    .serverName(requestClusterId)
                    .build();
        }
    }

    @Schema(description = "신청이 고른 공유 그룹")
    public record RequestedGroupDTO(
            @Schema(description = "그룹 ID", example = "4")
            Long groupId,
            @Schema(description = "그룹명", example = "vision-lab")
            String groupName,
            @Schema(description = "Ubuntu GID. 아직 만들어지지 않은 새 그룹이면 null", example = "70001", nullable = true)
            Long ubuntuGid,
            @Schema(description = "아직 만들어지지 않은 새 그룹(이 신청이 승인되면 만들어진다)인지", example = "true")
            boolean pending
    ) {
        public static RequestedGroupDTO fromEntity(Group group) {
            return new RequestedGroupDTO(group.getGroupId(), group.getGroupName(), group.getUbuntuGid(), group.isPending());
        }
    }

    @Schema(description = "신청자 정보")
    @Builder
    public record AdminUserInfo(
            @Schema(description = "사용자 고유 ID", example = "1")
            Long userId,
            @Schema(description = "이메일 주소", example = "yukyum6@gmail.com")
            String email,
            @Schema(description = "이름", example = "이수아")
            String name,
            @Schema(description = "학번", example = "202312345")
            String studentId,
            @Schema(description = "학과", example = "컴퓨터공학과")
            String department,
            @Schema(description = "전화번호", example = "010-1234-5678")
            String phone,
            @Schema(description = "계정 활성화 여부", example = "true")
            Boolean isActive
    ) {
        public static AdminUserInfo fromEntity(User user) {
            return AdminUserInfo.builder()
                    .userId(user.getUserId())
                    .email(user.getEmail())
                    .name(user.getName())
                    .studentId(user.getStudentId())
                    .department(user.getDepartment())
                    .phone(user.getPhone())
                    .isActive(user.getIsActive())
                    .build();
        }
    }

    public static SaveRequestResponseDTO fromEntity(Request request) {
        return fromEntityWithPorts(request, List.of(), List.of());
    }

    public static SaveRequestResponseDTO fromEntityWithPorts(
            Request request,
            List<PortMappingDTO> portMappings,
            List<PodExternalPortResponseDTO> podExternalPorts
    ) {
        return fromEntityWithPorts(request, portMappings, podExternalPorts,
                request.getRequestGroups().stream().map(RequestGroup::getGroup).toList(),
                request.getUser() == null ? List.of()
                        : request.getUser().getUserGroups().stream()
                                .filter(ug -> request.getServerName().equalsIgnoreCase(ug.getGroup().getServerName()))
                                .map(ug -> ug.getGroup().getUbuntuGid()).toList());
    }

    /** 목록 조회처럼 신청마다 그룹을 따로 읽지 않도록, 미리 모아 둔 신청 그룹과 계정 그룹 GID를 받는다. */
    public static SaveRequestResponseDTO fromEntityWithPorts(
            Request request,
            List<PortMappingDTO> portMappings,
            List<PodExternalPortResponseDTO> podExternalPorts,
            List<Group> requestedGroups,
            List<Long> ubuntuGids
    ) {
        if (request.getResourceGroup() == null) {
            throw new BusinessException(ErrorCode.RESOURCE_GROUP_NOT_FOUND);
        }
        if (request.getUser() == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        if (request.getContainerImage() == null) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        }

        return SaveRequestResponseDTO.builder()
                .requestId(request.getRequestId())
                .test(request.isTest())
                .resourceGroupId(request.getResourceGroup().getRsgroupId())
                .resourceGroup(AdminResourceGroupInfo.fromEntity(request.getResourceGroup(), request.getServerName()))
                .user(AdminUserInfo.fromEntity(request.getUser()))
                .imageId(request.getContainerImage().getImageId())
                .imageName(request.getContainerImage().getImageName())
                .imageVersion(request.getContainerImage().getImageVersion())
                .ubuntuUsername(request.getUbuntuUsername())
                .ubuntuUid(request.getUbuntuUid())
                .ubuntuGid(request.getUbuntuGid())
                .ubuntuGids(ubuntuGids)
                .requestedGroups(requestedGroups.stream()
                        .map(RequestedGroupDTO::fromEntity)
                        .sorted(Comparator.comparing(RequestedGroupDTO::groupName))
                        .toList())
                .usagePurpose(request.getUsagePurpose())
                .formAnswers(request.getFormAnswers())
                .expiresAt(request.getExpiresAt())
                .status(request.getStatus())
                .nodeName(request.getNodeName())
                .approvedAt(request.getApprovedAt())
                .comment(request.getAdminComment())
                .portMappings(portMappings)
                .podExternalPorts(podExternalPorts)
                .createdAt(request.getCreatedAt())
                .updatedAt(request.getUpdatedAt())
                .build();
    }
}
