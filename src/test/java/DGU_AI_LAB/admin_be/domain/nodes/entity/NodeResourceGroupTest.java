package DGU_AI_LAB.admin_be.domain.nodes.entity;

import DGU_AI_LAB.admin_be.domain.gpus.entity.Gpu;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** GPU 종류가 섞인 노드(LAB5: RTX A6000 + RTX PRO 5000)를 리소스 그룹마다 나눠 내놓는 규칙. */
class NodeResourceGroupTest {

    private final ResourceGroup a6000 = new ResourceGroup(6, "RTX A6000 Cluster", "RTX A6000", "LAB");
    private final ResourceGroup pro5000 = new ResourceGroup(9, "RTX PRO 5000 Cluster", "RTX PRO 5000", "LAB");
    private final ResourceGroup other = new ResourceGroup(4, "RTX 3090 Cluster", "RTX 3090", "LAB");

    private Node mixedNode() {
        Node node = Node.builder().nodeId("LAB5").resourceGroup(a6000).memorySizeGB(128).cpuCoreCount(32).build();
        for (int i = 0; i < 3; i++) {
            node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX A6000").ramGb(48).build());
        }
        for (int i = 0; i < 4; i++) {
            node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX PRO 5000 72GB Blackwell").ramGb(72)
                    .resourceGroup(pro5000).build());
        }
        return node;
    }

    @Test
    void 섞인_노드는_그룹마다_그_그룹의_GPU만_내놓는다() {
        Node node = mixedNode();

        assertThat(node.getNumberGpu(a6000)).isEqualTo(3);
        assertThat(node.getGpuModels(a6000)).containsExactly("RTX A6000");
        assertThat(node.getNumberGpu(pro5000)).isEqualTo(4);
        assertThat(node.getGpuModels(pro5000)).containsExactly("RTX PRO 5000 72GB Blackwell");
        assertThat(node.getNumberGpu()).isEqualTo(7);
    }

    @Test
    void 섞인_노드는_두_그룹의_신청을_받고_다른_그룹은_받지_않는다() {
        Node node = mixedNode();

        assertThat(node.serves(a6000)).isTrue();
        assertThat(node.serves(pro5000)).isTrue();
        assertThat(node.serves(other)).isFalse();
        assertThat(node.servedResourceGroups()).containsExactly(a6000, pro5000);
    }

    @Test
    void GPU에_그룹이_없으면_노드의_그룹을_따른다() {
        Node node = Node.builder().nodeId("LAB1").resourceGroup(other).memorySizeGB(128).cpuCoreCount(32).build();
        node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX 3090").ramGb(24).build());

        assertThat(node.serves(other)).isTrue();
        assertThat(node.getNumberGpu(other)).isEqualTo(1);
        assertThat(node.servedResourceGroups()).containsExactly(other);
    }

    @Test
    void GPU를_모두_다른_그룹에_내놓은_노드는_노드의_그룹_신청을_받지_않는다() {
        Node node = Node.builder().nodeId("LAB5").resourceGroup(a6000).memorySizeGB(128).cpuCoreCount(32).build();
        node.getGpus().add(Gpu.builder().node(node).gpuModel("RTX PRO 5000 72GB Blackwell").ramGb(72)
                .resourceGroup(pro5000).build());

        assertThat(node.serves(a6000)).isFalse();
        assertThat(node.servedResourceGroups()).containsExactly(pro5000);
    }

    @Test
    void GPU가_없는_노드는_노드의_그룹만_받는다() {
        Node node = Node.builder().nodeId("cpu1").resourceGroup(other).memorySizeGB(64).cpuCoreCount(16).build();

        assertThat(node.serves(other)).isTrue();
        assertThat(node.serves(a6000)).isFalse();
        assertThat(node.getNumberGpu(other)).isZero();
    }
}
