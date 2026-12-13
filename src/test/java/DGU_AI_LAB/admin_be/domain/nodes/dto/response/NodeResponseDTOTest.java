package DGU_AI_LAB.admin_be.domain.nodes.dto.response;

import DGU_AI_LAB.admin_be.domain.gpus.entity.Gpu;
import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 관리자 이동 화면이 신청 그룹 기준으로 후보·GPU 수를 보이도록, 노드 응답은 그룹별 GPU 수를 함께 준다. */
class NodeResponseDTOTest {

    private final ResourceGroup a6000 = new ResourceGroup(6, "RTX A6000 Cluster", "RTX A6000", "LAB");
    private final ResourceGroup pro5000 = new ResourceGroup(9, "RTX PRO 5000 Cluster", "RTX PRO 5000", "LAB");

    @Test
    void 섞인_노드는_그룹마다_GPU_수를_나눠_준다() {
        Node node = Node.builder().nodeId("LAB5").resourceGroup(a6000).memorySizeGB(128).cpuCoreCount(32).build();
        for (int i = 0; i < 3; i++) {
            node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX A6000").ramGb(48).build());
        }
        for (int i = 0; i < 4; i++) {
            node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX PRO 5000 72GB Blackwell").ramGb(72)
                    .resourceGroup(pro5000).build());
        }

        NodeResponseDTO dto = NodeResponseDTO.fromEntity(node);

        assertThat(dto.numberGpu()).isEqualTo(7);
        assertThat(dto.resourceGroupName()).isEqualTo("RTX A6000 Cluster");
        assertThat(dto.resourceGroups()).containsExactly(
                new NodeResponseDTO.ServedResourceGroup(6, "RTX A6000 Cluster", 3),
                new NodeResponseDTO.ServedResourceGroup(9, "RTX PRO 5000 Cluster", 4));
    }

    @Test
    void 일반_노드는_노드의_그룹_하나만_준다() {
        Node node = Node.builder().nodeId("LAB1").resourceGroup(a6000).memorySizeGB(128).cpuCoreCount(32).build();
        node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX A6000").ramGb(48).build());

        assertThat(NodeResponseDTO.fromEntity(node).resourceGroups())
                .containsExactly(new NodeResponseDTO.ServedResourceGroup(6, "RTX A6000 Cluster", 1));
    }

    @Test
    void 메모리_limit_과_보장량을_함께_준다() {
        Node node = Node.builder().nodeId("LAB9").resourceGroup(a6000).memorySizeGB(949).memoryRequestGB(32)
                .cpuCoreCount(32).build();

        NodeResponseDTO dto = NodeResponseDTO.fromEntity(node);

        assertThat(dto.memorySizeGB()).isEqualTo(949);
        assertThat(dto.memoryRequestGB()).isEqualTo(32);
    }
}
