package DGU_AI_LAB.admin_be.domain.nodes.dto.response;

import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;

import java.util.List;

@Schema(description = "노드 응답 DTO")
@Builder
public record NodeResponseDTO(
        @Schema(description = "노드 ID", example = "farm1")
        String nodeId,
        @Schema(description = "노드가 속한 클러스터", example = "LAB")
        String serverName,
        @Schema(description = "소속 리소스 그룹명", example = "3090ti")
        String resourceGroupName,
        @Schema(description = "메모리 크기(GB). 이 노드 Pod 의 메모리 limit 으로 쓴다", example = "128")
        Integer memorySizeGB,
        @Schema(description = "Pod 메모리 보장량 request(GB). 비어 있으면 config-server 기본값", example = "32", nullable = true)
        Integer memoryRequestGB,
        @Schema(description = "CPU 코어 수", example = "32")
        Integer cpuCoreCount,
        @Schema(description = "GPU 개수(노드 전체)", example = "4")
        Integer numberGpu,
        @Schema(description = "이 노드가 신청을 받는 리소스 그룹과 그룹별 GPU 수. 보통 하나이고, GPU 종류가 섞인 노드(LAB5)는 여럿이다.")
        List<ServedResourceGroup> resourceGroups
) {
    @Schema(description = "노드가 신청을 받는 리소스 그룹 하나")
    public record ServedResourceGroup(
            @Schema(description = "리소스 그룹 ID", example = "6") Integer rsgroupId,
            @Schema(description = "리소스 그룹명", example = "RTX A6000 Cluster") String resourceGroupName,
            @Schema(description = "이 그룹 신청이 받는 GPU 수", example = "3") Integer numberGpu
    ) {}

    public static NodeResponseDTO fromEntity(Node node) {
        return NodeResponseDTO.builder()
                .nodeId(node.getNodeId())
                .serverName(node.getResourceGroup().getServerName())
                .resourceGroupName(node.getResourceGroup().getResourceGroupName())
                .memorySizeGB(node.getMemorySizeGB())
                .memoryRequestGB(node.getMemoryRequestGB())
                .cpuCoreCount(node.getCpuCoreCount())
                .numberGpu(node.getNumberGpu())
                .resourceGroups(node.servedResourceGroups().stream()
                        .map(rg -> new ServedResourceGroup(rg.getRsgroupId(), rg.getResourceGroupName(), node.getNumberGpu(rg)))
                        .toList())
                .build();
    }
}
