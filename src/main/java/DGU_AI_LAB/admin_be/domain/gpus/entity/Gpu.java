package DGU_AI_LAB.admin_be.domain.gpus.entity;

import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import jakarta.persistence.*;
import lombok.*;

import java.util.Objects;

@Entity
@Table(name = "gpus")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Gpu {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "gpu_id", nullable = false)
    private Long gpuId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "node_id", nullable = false)
    private Node node;

    /**
     * ex. RTX4050, A3000
     */
    @Column(name = "gpu_model", nullable = false, length = 100)
    private String gpuModel;

    @Column(name = "RAM_GB", nullable = false)
    private Integer ramGb;

    /**
     * 이 GPU만 다른 리소스 그룹으로 내놓을 때의 그룹. 비어 있으면 노드의 그룹을 따른다.
     * 한 노드에 종류가 다른 GPU가 섞여 있을 때(예: LAB5의 RTX A6000과 RTX PRO 5000) 종류마다 다른 그룹으로 신청받는 데 쓴다.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rsgroup_id")
    private ResourceGroup resourceGroup;

    @Builder
    public Gpu(Node node, String gpuModel, Integer ramGb, ResourceGroup resourceGroup) {
        this.node = node;
        this.gpuModel = gpuModel;
        this.ramGb = ramGb;
        this.resourceGroup = resourceGroup;
    }

    /** 이 GPU가 실제로 속한 리소스 그룹. GPU에 따로 정하지 않았으면 노드의 그룹이다. */
    public ResourceGroup effectiveResourceGroup() {
        if (resourceGroup != null) {
            return resourceGroup;
        }
        return node == null ? null : node.getResourceGroup();
    }

    public boolean belongsTo(ResourceGroup group) {
        ResourceGroup effective = effectiveResourceGroup();
        return group != null && effective != null
                && Objects.equals(effective.getRsgroupId(), group.getRsgroupId());
    }
}
