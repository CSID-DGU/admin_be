package DGU_AI_LAB.admin_be.domain.nodes.entity;

import DGU_AI_LAB.admin_be.domain.gpus.entity.Gpu;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import jakarta.persistence.*;
import lombok.*;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Entity
@Table(name = "nodes")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(of = "nodeId")
public class Node {

    /**
     * ex. LAB, FARM ...
     */
    @Id
    @Column(name = "node_id", length = 100)
    private String nodeId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rsgroup_id", nullable = false)
    private ResourceGroup resourceGroup;

    @Column(name = "memory_size_GB", nullable = false)
    private Integer memorySizeGB;

    /** Pod 메모리 request(GB). 비어 있으면 config-server 기본값을 쓴다. memorySizeGB 는 limit 이다. */
    @Column(name = "memory_request_GB")
    private Integer memoryRequestGB;

    @Column(name = "CPU_core_count", nullable = false)
    private Integer cpuCoreCount;

    @OneToMany(mappedBy = "node", fetch = FetchType.LAZY)
    private Set<Gpu> gpus = new LinkedHashSet<>();

    @Builder
    public Node(String nodeId, ResourceGroup resourceGroup, Integer memorySizeGB, Integer memoryRequestGB,
                Integer cpuCoreCount) {
        this.nodeId = nodeId;
        this.resourceGroup = resourceGroup;
        this.memorySizeGB = memorySizeGB;
        this.memoryRequestGB = memoryRequestGB;
        this.cpuCoreCount = cpuCoreCount;
    }

    /** 노드에 꽂힌 GPU 전체 수. 신청에 줄 GPU는 {@link #getNumberGpu(ResourceGroup)}을 쓴다. */
    public int getNumberGpu() {
        return gpus == null ? 0 : gpus.size();
    }

    /** 노드에 꽂힌 GPU 종류 전체. 신청에 줄 GPU는 {@link #getGpuModels(ResourceGroup)}을 쓴다. */
    public List<String> getGpuModels() {
        if (gpus == null) {
            return List.of();
        }
        return gpus.stream().map(Gpu::getGpuModel).distinct().sorted().toList();
    }

    /** 이 리소스 그룹으로 신청한 컨테이너에 줄 GPU. 섞인 노드에서는 그 그룹에 속한 종류만 고른다. */
    public List<Gpu> gpusIn(ResourceGroup group) {
        if (gpus == null) {
            return List.of();
        }
        return gpus.stream().filter(g -> g.belongsTo(group)).toList();
    }

    public int getNumberGpu(ResourceGroup group) {
        return gpusIn(group).size();
    }

    public List<String> getGpuModels(ResourceGroup group) {
        return gpusIn(group).stream().map(Gpu::getGpuModel).distinct().sorted().toList();
    }

    /**
     * 이 노드가 그 리소스 그룹의 신청을 받는가. 그 그룹 GPU가 하나라도 있으면 받는다. GPU가 없는 노드는 노드의 그룹만 받는다.
     * GPU를 모두 다른 그룹으로 내놓은 노드는 노드의 그룹이라도 받지 않는다 — 받으면 GPU 없는 컨테이너가 생긴다.
     */
    public boolean serves(ResourceGroup group) {
        if (gpus == null || gpus.isEmpty()) {
            return group != null && resourceGroup != null
                    && Objects.equals(resourceGroup.getRsgroupId(), group.getRsgroupId());
        }
        return gpus.stream().anyMatch(g -> g.belongsTo(group));
    }

    /** 이 노드가 신청을 받는 리소스 그룹들. 보통은 노드의 그룹 하나다. */
    public List<ResourceGroup> servedResourceGroups() {
        if (gpus == null || gpus.isEmpty()) {
            return resourceGroup == null ? List.of() : List.of(resourceGroup);
        }
        Map<Integer, ResourceGroup> byId = new LinkedHashMap<>();
        gpus.stream().map(Gpu::effectiveResourceGroup).filter(Objects::nonNull)
                .forEach(rg -> byId.putIfAbsent(rg.getRsgroupId(), rg));
        return List.copyOf(byId.values());
    }
}
