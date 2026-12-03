package DGU_AI_LAB.admin_be.domain.nodes.repository;

import DGU_AI_LAB.admin_be.domain.nodes.entity.Node;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface NodeRepository extends JpaRepository<Node, String> {
    @Query("SELECT DISTINCT n FROM Node n JOIN FETCH n.resourceGroup LEFT JOIN FETCH n.gpus WHERE n.nodeId = :nodeId")
    Optional<Node> findByIdWithGpus(@Param("nodeId") String nodeId);

    /**
     * 이 리소스 그룹의 신청을 받는 노드({@link Node#serves}와 같은 규칙). 그 그룹 GPU가 하나라도 있는 노드와, GPU가 없는
     * 노드 중 노드의 그룹이 같은 것이다. GPU 행에 그룹이 따로 없으면 노드의 그룹을 따르므로, 섞인 노드가 없는 동안은
     * 예전(노드의 그룹으로만 찾기)과 결과가 같다. GPU를 쓰는 호출부가 많아 GPU도 함께 읽는다.
     */
    @Query("""
        SELECT DISTINCT n FROM Node n LEFT JOIN FETCH n.gpus
        WHERE EXISTS (SELECT g.gpuId FROM Gpu g LEFT JOIN g.resourceGroup grg
                      WHERE g.node = n AND (grg = :rg OR (grg IS NULL AND n.resourceGroup = :rg)))
           OR (n.resourceGroup = :rg AND NOT EXISTS (SELECT g2.gpuId FROM Gpu g2 WHERE g2.node = n))
    """)
    List<Node> findAllByResourceGroup(@Param("rg") ResourceGroup resourceGroup);

    /** {@link #findAllByResourceGroup}의 여러 그룹판. 어느 그룹의 노드인지는 {@link Node#serves}로 가른다. */
    @Query("""
        SELECT DISTINCT n FROM Node n LEFT JOIN FETCH n.gpus
        WHERE EXISTS (SELECT g.gpuId FROM Gpu g LEFT JOIN g.resourceGroup grg
                      WHERE g.node = n AND (grg IN :rgs OR (grg IS NULL AND n.resourceGroup IN :rgs)))
           OR (n.resourceGroup IN :rgs AND NOT EXISTS (SELECT g2.gpuId FROM Gpu g2 WHERE g2.node = n))
    """)
    List<Node> findAllByResourceGroupIn(@Param("rgs") Collection<ResourceGroup> resourceGroups);
}
