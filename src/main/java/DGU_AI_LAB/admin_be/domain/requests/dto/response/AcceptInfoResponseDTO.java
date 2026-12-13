package DGU_AI_LAB.admin_be.domain.requests.dto.response;

import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import DGU_AI_LAB.admin_be.domain.portRequests.entity.PortRequests;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.RequestGroup;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.entity.UserGroup;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import DGU_AI_LAB.admin_be.domain.groups.entity.Group;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

@Schema(description = "인프라 요청 승인 정보 응답 DTO")
@Builder
public record AcceptInfoResponseDTO(

        @Schema(description = "신청이 속한 클러스터", example = "FARM")
        String cluster_id,
        @Schema(description = "Ubuntu 사용자명", example = "test2014")
        String username,
        @Schema(description = "컨테이너 이미지 (이름:버전)", example = "cuda:11.8")
        String image,
        @Schema(description = "FARM 공용 그룹 목록 (GID + 그룹명). LAB은 빈 목록")
        List<GroupDTO> groups,
        @Schema(description = "GPU 노드 목록")
        List<GpuNodeDTO> gpu_nodes,
        @Schema(description = "추가 포트 목록")
        List<AdditionalPortDTO> additional_ports,
        @Schema(description = "초기 로그인 비밀번호의 SHA-512 crypt 해시($6$...). 계정 생성 뒤에는 비어 있다")
        String passwd_hash,
        @Schema(description = "noVNC 활성화 여부")
        Boolean enable_vnc
) {
    @Schema(description = "그룹 정보")
    @Builder
    public record GroupDTO(
            @Schema(description = "Ubuntu GID. 아직 만들어지지 않은 새 그룹(승인 대기)은 null", example = "10004", nullable = true)
            Long gid,
            @Schema(description = "그룹명", example = "ailab")
            String name
    ) {}

    @Schema(description = "GPU 노드 정보")
    @Builder
    public record GpuNodeDTO(
            @Schema(description = "노드명", example = "farm2")
            String node_name,
            @Schema(description = "GPU 수", example = "2")
            int num_gpu,
            @Schema(description = "이 노드에서 컨테이너에 넣을 GPU 종류. 신청한 리소스 그룹에 속한 종류만 들어간다", example = "[\"RTX A5000\"]")
            List<String> gpu_models,
            @Schema(description = "CPU 제한 (k8s 포맷)", example = "4000m")
            String cpu_limit,
            @Schema(description = "메모리 제한 (k8s 포맷)", example = "8192Mi")
            String memory_limit,
            @Schema(description = "메모리 보장량 request (k8s 포맷). 노드에 값이 없으면 null 이고 config-server 기본값을 쓴다",
                    example = "32768Mi", nullable = true)
            String memory_request
    ) {}

    @Schema(description = "추가 포트 정보")
    @Builder
    public record AdditionalPortDTO(
            @Schema(description = "내부 포트 번호", example = "8888")
            Integer internal_port,
            @Schema(description = "포트 사용 목적", example = "jupyter")
            String usage_purpose
    ) {}

    /** 노드에 보장량을 안 정했으면(null 또는 0 이하) null 을 보내 config-server 기본값을 쓰게 한다. */
    static String memoryRequest(Integer gb) {
        return gb == null || gb <= 0 ? null : gb * 1024 + "Mi";
    }

    public static AcceptInfoResponseDTO fromEntity(
            String clusterId,
            Request request,
            List<PortRequests> portRequests,
            List<Node> nodes
    ) {
        var image = request.getContainerImage();

        // FARM은 계정(User) 단위 그룹 전체에 이 신청의 그룹을 더해 보낸다. 계정 그룹만 보내면 마이그레이션·
        // 재프로비저닝 때 다른 컨테이너에서 얻은 그룹이 빠지지 않는다. 이 신청의 그룹은 Pod 생성이
        // 끝난 뒤(completeApprovalJob)에야 계정으로 옮겨지므로, 여기서 더하지 않으면 그룹을 받으려고
        // 낸 신청의 첫 컨테이너에 그 그룹이 없다. 그룹 기능이 없는 LAB에는 빈 목록을 보낸다.
        //
        // 그룹 자체(행 번호)로 중복을 거른다. gid 로 거르면 승인 대기 그룹(gid 없음)끼리 null 하나로 합쳐진다.
        // 승인 대기 그룹은 gid 없이 이름만 보내고, 이 신청의 생성 작업이 같은 작업에서 발급한 gid 로 채워 쓴다.
        List<GroupDTO> groupDTOList = List.of();
        if (User.PRIMARY_SERVER.equalsIgnoreCase(clusterId)
                && User.PRIMARY_SERVER.equalsIgnoreCase(request.getServerName())) {
            Set<Group> groups = new LinkedHashSet<>();
            Stream.concat(
                    request.getUser().getUserGroups().stream().map(UserGroup::getGroup),
                    request.getRequestGroups().stream().map(RequestGroup::getGroup)
            ).forEach(groups::add);
            groupDTOList = groups.stream()
                    .map(g -> GroupDTO.builder()
                            .gid(g.getUbuntuGid())
                            .name(g.getGroupName())
                            .build())
                    .toList();
        }

        // 한 노드에 종류가 다른 GPU가 섞여 있으면(LAB5) 그룹마다 다른 GPU를 내놓는다. 신청한 그룹의 GPU만 보내야
        // config-server가 그 종류만 컨테이너에 넣는다 — 노드 전체를 보내면 다른 그룹의 GPU까지 보인다.
        var resourceGroup = request.getResourceGroup();
        List<GpuNodeDTO> gpuNodeDTOList = nodes.stream()
                .filter(node -> request.getPinnedNode() == null || request.getPinnedNode().equals(node.getNodeId()))
                .filter(node -> node.serves(resourceGroup))
                .map(node -> GpuNodeDTO.builder()
                        .node_name(node.getNodeId())
                        .num_gpu(node.getNumberGpu(resourceGroup))
                        .gpu_models(node.getGpuModels(resourceGroup))
                        .cpu_limit(node.getCpuCoreCount() * 1000 + "m")
                        .memory_limit(node.getMemorySizeGB() * 1024 + "Mi")
                        .memory_request(memoryRequest(node.getMemoryRequestGB()))
                        .build())
                .toList();

        List<AdditionalPortDTO> additionalPortDTOList = portRequests.stream()
                .map(portRequest -> AdditionalPortDTO.builder()
                        .internal_port(portRequest.getInternalPort())
                        .usage_purpose(portRequest.getUsagePurpose())
                        .build())
                .toList();

        return AcceptInfoResponseDTO.builder()
                .cluster_id(clusterId)
                .username(request.getUbuntuUsername())
                .image(image.getImageName() + ":" + image.getImageVersion())
                .groups(groupDTOList)
                .gpu_nodes(gpuNodeDTOList)
                .additional_ports(additionalPortDTOList)
                .passwd_hash(request.getUser().getUbuntuPasswordHash())
                .enable_vnc(request.isEnableVnc())
                .build();
    }
}
