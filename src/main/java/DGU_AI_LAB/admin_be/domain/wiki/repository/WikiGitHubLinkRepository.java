package DGU_AI_LAB.admin_be.domain.wiki.repository;

import DGU_AI_LAB.admin_be.domain.wiki.entity.WikiGitHubLink;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WikiGitHubLinkRepository extends JpaRepository<WikiGitHubLink, Long> {
    boolean existsByGithubId(long githubId);
}
