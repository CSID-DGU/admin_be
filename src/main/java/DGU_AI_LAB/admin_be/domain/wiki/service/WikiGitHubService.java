package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.wiki.entity.WikiGitHubLink;
import DGU_AI_LAB.admin_be.domain.wiki.repository.WikiGitHubLinkRepository;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static DGU_AI_LAB.admin_be.error.ErrorCode.*;

@Service
public class WikiGitHubService {
    public record Status(boolean enabled, String login) {}
    public record Challenge(UUID attempt, String userCode, int expiresIn) {}
    public record Verified(String login) {}

    private static final int LIFETIME_SECONDS = 600;

    // 공개할 수 있는 일회용 코드와 Provi에서 사용하는 요청 ID는 서로 독립적이다.
    private static final class Pending {
        final UUID attempt = UUID.randomUUID();
        final String code = "provi-wiki-" + UUID.randomUUID();
        final Instant expires;
        GitHubGistClient.Profile profile;

        Pending(Instant now) {
            expires = now.plusSeconds(LIFETIME_SECONDS);
        }
    }

    private final ConcurrentHashMap<Long, Pending> pending = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Instant> nextCheck = new ConcurrentHashMap<>();
    private final GitHubGistClient github;
    private final WikiGitHubLinkRepository links;
    private final Clock clock;

    @Autowired
    WikiGitHubService(GitHubGistClient github, WikiGitHubLinkRepository links) {
        this(github, links, Clock.systemUTC());
    }

    WikiGitHubService(GitHubGistClient github, WikiGitHubLinkRepository links, Clock clock) {
        this.github = github;
        this.links = links;
        this.clock = clock;
    }

    public Status status(long userId) {
        return new Status(github.enabled(), links.findById(userId).map(WikiGitHubLink::getLogin).orElse(null));
    }

    public Challenge start(long userId) {
        if (!github.enabled()) throw new BusinessException(GITHUB_UNAVAILABLE);
        if (links.existsById(userId)) throw new BusinessException(GITHUB_LINK_CONFLICT);
        var flow = new Pending(clock.instant());
        pending.put(userId, flow);
        return new Challenge(flow.attempt, flow.code, LIFETIME_SECONDS);
    }

    public Verified verify(long userId, UUID attempt, String url) {
        Pending flow = current(userId, attempt);
        synchronized (flow) {
            if (flow.profile != null) return new Verified(flow.profile.login());
            Instant now = clock.instant();
            nextCheck.compute(userId, (key, next) -> {
                if (next != null && now.isBefore(next)) throw new BusinessException(GITHUB_LINK_WAIT);
                return now.plusSeconds(3);
            });
            GitHubGistClient.Profile profile;
            try {
                profile = github.verify(url, flow.code);
            } catch (BusinessException e) {
                if (e.getErrorCode() == GITHUB_GIST_PUBLIC) pending.remove(userId, flow);
                throw e;
            }
            // GitHub 응답을 기다리는 도중 취소, 재발급, 만료된 요청은 무효다.
            current(userId, attempt);
            flow.profile = profile;
            return new Verified(profile.login());
        }
    }

    public Status confirm(long userId, UUID attempt) {
        Pending flow = current(userId, attempt);
        synchronized (flow) {
            if (flow.profile == null || !clock.instant().isBefore(flow.expires) || !pending.remove(userId, flow)) {
                throw new BusinessException(GITHUB_LINK_EXPIRED);
            }
            var profile = flow.profile;
            if (links.existsByGithubId(profile.id())) throw new BusinessException(GITHUB_LINK_CONFLICT);
            try {
                links.saveAndFlush(new WikiGitHubLink(userId, profile.id(), profile.login()));
            } catch (DataIntegrityViolationException conflict) {
                throw new BusinessException(GITHUB_LINK_CONFLICT);
            }
            return new Status(github.enabled(), profile.login());
        }
    }

    public void cancel(long userId, UUID attempt) {
        pending.computeIfPresent(userId, (id, flow) -> flow.attempt.equals(attempt) ? null : flow);
    }

    public void unlink(long userId) {
        pending.remove(userId);
        links.deleteById(userId);
    }

    private Pending current(long userId, UUID attempt) {
        Pending flow = pending.get(userId);
        if (flow == null || !flow.attempt.equals(attempt) || !clock.instant().isBefore(flow.expires)) {
            throw new BusinessException(GITHUB_LINK_EXPIRED);
        }
        return flow;
    }

    @Scheduled(fixedDelay = 60000)
    void expire() {
        Instant now = clock.instant();
        pending.values().removeIf(flow -> !now.isBefore(flow.expires));
        nextCheck.values().removeIf(next -> !now.isBefore(next));
    }
}
