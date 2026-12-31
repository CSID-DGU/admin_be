package DGU_AI_LAB.admin_be.domain.wiki.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "wiki_github_links")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WikiGitHubLink {
    @Id
    @Column(name = "user_id")
    private Long userId;
    @Getter
    @Column(name = "github_id", nullable = false, unique = true)
    private long githubId;
    @Getter
    @Column(nullable = false, length = 39)
    private String login;
    @Column(nullable = false)
    private LocalDateTime linkedAt;
    @Version
    private Long version;

    public WikiGitHubLink(Long userId, long githubId, String login) {
        this.userId = userId;
        this.githubId = githubId;
        this.login = login;
        this.linkedAt = LocalDateTime.now();
    }
}
