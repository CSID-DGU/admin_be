package DGU_AI_LAB.admin_be.domain.wiki.repository;

import DGU_AI_LAB.admin_be.domain.wiki.entity.WikiComment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface WikiCommentRepository extends JpaRepository<WikiComment, Long> {
    List<WikiComment> findByPagePathOrderById(String pagePath);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from WikiComment c where c.id = :id")
    Optional<WikiComment> lockById(@Param("id") Long id);

    @Query("select coalesce(c.parentId, c.id) from WikiComment c where c.id = :id")
    Optional<Long> findRootId(@Param("id") Long id);

    boolean existsByParentId(Long parentId);
}
