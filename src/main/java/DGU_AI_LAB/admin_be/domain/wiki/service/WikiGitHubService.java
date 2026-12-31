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
    public record Challenge(UUID attempt, String userCode, int expiresIn, int interval) {}
    public record Progress(String login, int interval) {}

    // 단일 백엔드에서만 잠깐 유지한다. 서버가 재시작되면 진행 중인 인증만 다시 시작한다.
    private static final class Pending {
        final UUID attempt = UUID.randomUUID();
        final Instant expires;
        volatile Instant nextPoll;
        int interval;
        String deviceCode;
        GitHubDeviceClient.Profile profile;

        Pending(GitHubDeviceClient.Device device, Instant now) {
            deviceCode = device.deviceCode();
            expires = now.plusSeconds(device.expiresIn());
            interval = device.interval();
            nextPoll = now.plusSeconds(interval);
        }
    }

    private final ConcurrentHashMap<Long, Pending> pending = new ConcurrentHashMap<>();
    private final GitHubDeviceClient github;
    private final WikiGitHubLinkRepository links;
    private final Clock clock;

    @Autowired
    WikiGitHubService(GitHubDeviceClient github, WikiGitHubLinkRepository links) {
        this(github, links, Clock.systemUTC());
    }

    WikiGitHubService(GitHubDeviceClient github, WikiGitHubLinkRepository links, Clock clock) {
        this.github = github;
        this.links = links;
        this.clock = clock;
    }

    public Status status(long userId) {
        return new Status(github.enabled(), links.findById(userId).map(WikiGitHubLink::getLogin).orElse(null));
    }

    public Challenge start(long userId) {
        if (links.existsById(userId)) throw new BusinessException(GITHUB_LINK_CONFLICT);
        var old = pending.get(userId);
        if (old != null && clock.instant().isBefore(old.nextPoll)) throw new BusinessException(GITHUB_LINK_WAIT);
        var device = github.begin();
        var flow = new Pending(device, clock.instant());
        pending.put(userId, flow);
        return new Challenge(flow.attempt, device.userCode(), device.expiresIn(), flow.interval);
    }

    public Progress poll(long userId, UUID attempt) {
        Pending flow = current(userId, attempt);
        synchronized (flow) {
            if (flow.profile != null) return new Progress(flow.profile.login(), 0);
            if (clock.instant().isBefore(flow.nextPoll)) return new Progress(null, flow.interval);
            GitHubDeviceClient.Poll result;
            try {
                result = github.poll(flow.deviceCode);
            } catch (BusinessException e) {
                pending.remove(userId, flow);
                throw e;
            }
            current(userId, attempt);
            if (result.profile() == null) {
                flow.interval += result.backoff();
                flow.nextPoll = clock.instant().plusSeconds(flow.interval);
                return new Progress(null, flow.interval);
            }
            flow.deviceCode = null;
            flow.profile = result.profile();
            return new Progress(flow.profile.login(), 0);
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
        pending.values().removeIf(flow -> !clock.instant().isBefore(flow.expires));
    }
}
