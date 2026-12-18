package DGU_AI_LAB.admin_be.domain.home.service;

import DGU_AI_LAB.admin_be.domain.home.entity.HomeCleanup;
import DGU_AI_LAB.admin_be.domain.home.entity.HomeCleanupStatus;
import DGU_AI_LAB.admin_be.domain.home.repository.HomeCleanupRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 홈 삭제 시도의 상태 전이. 작업 등록·결과 조회 같은 외부 호출은 여기서 하지 않는다 — 호출자가 트랜잭션 밖에서 한다.
 */
@Service
@RequiredArgsConstructor
public class HomeCleanupService {

    /** 같은 종료 시각에 대해 다시 등록하지 않는 상태. 실패한 시도는 다음 날 다시 한다. */
    private static final List<HomeCleanupStatus> SETTLED_OR_RUNNING =
            List.of(HomeCleanupStatus.PROCESSING, HomeCleanupStatus.DELETED);

    private final UserRepository userRepository;
    private final HomeCleanupRepository cleanupRepository;
    private final HomeRetentionPolicy retentionPolicy;

    /** 등록할 작업의 내용. 엔티티를 트랜잭션 밖으로 내보내지 않으려고 값만 담는다. */
    public record Target(Long cleanupId, String ubuntuUsername, Long ubuntuUid, LocalDateTime lastContainerEndedAt,
                         Long sizeBytes, String serverName) {
        public Target(Long id, String username, Long uid, LocalDateTime endedAt, Long bytes) {
            this(id, username, uid, endedAt, bytes, "FARM");
        }
        public Target(Long cleanupId, String ubuntuUsername, Long ubuntuUid, LocalDateTime lastContainerEndedAt) {
            this(cleanupId, ubuntuUsername, ubuntuUid, lastContainerEndedAt, null);
        }

        static Target of(HomeCleanup cleanup) {
            return new Target(cleanup.getHomeCleanupId(), cleanup.getUbuntuUsername(), cleanup.getUbuntuUid(),
                    cleanup.getLastContainerEndedAt(), cleanup.getSizeBytes(), cleanup.getServerName());
        }
    }

    /**
     * 지워야 할 홈이면 삭제 시도를 만든다. 후보 조회 뒤 새로 신청했거나 이미 처리됐을 수 있어 여기서 다시 본다.
     * 사용자 행을 잠그고 본다 — 신청 생성도 같은 행을 잠그므로, 확인과 시도 생성 사이에 새 신청이 끼어들지 못한다.
     *
     * @return 작업을 등록해야 하면 그 내용
     */
    @Transactional
    public Optional<Target> begin(Long userId, LocalDateTime now) {
        return begin(userId, User.PRIMARY_SERVER, now);
    }

    @Transactional
    public Optional<Target> begin(Long userId, String serverName, LocalDateTime now) {
        serverName = DGU_AI_LAB.admin_be.global.cluster.ClusterId.canonical(serverName);
        User user = userRepository.findByIdForUpdate(userId).orElseThrow();
        if (user.getUbuntuUsername() == null || user.ubuntuAccount(serverName).map(a -> a.getUid()).isEmpty()
                || user.hasOpenRequest(serverName)) {
            return Optional.empty();
        }
        Optional<LocalDateTime> endedAt = user.lastContainerEndedAt(serverName)
                .filter(ended -> ended.isBefore(retentionPolicy.deletableEndedBefore(now)));
        if (endedAt.isEmpty() || !retentionPolicy.eligible(serverName, endedAt.get().toLocalDate())
                || cleanupRepository.existsByUser_UserIdAndServerNameAndStatusInAndLastContainerEndedAtGreaterThanEqual(
                userId, serverName, SETTLED_OR_RUNNING, endedAt.get())) {
            return Optional.empty();
        }
        return Optional.of(Target.of(cleanupRepository.save(HomeCleanup.start(user, serverName, endedAt.get()))));
    }

    /** 홈을 지우는 중인지. 그 사이 새 신청은 받지 않는다 — 승인되면 지워지는 홈 위에 컨테이너가 뜬다. */
    @Transactional(readOnly = true)
    public boolean isDeleting(Long userId) {
        return cleanupRepository.existsByUser_UserIdAndStatus(userId, HomeCleanupStatus.PROCESSING);
    }

    @Transactional(readOnly = true)
    public boolean isDeleting(Long userId, String serverName) {
        return cleanupRepository.existsByUser_UserIdAndServerNameAndStatus(userId,
                DGU_AI_LAB.admin_be.global.cluster.ClusterId.canonical(serverName), HomeCleanupStatus.PROCESSING);
    }

    @Transactional
    public void recordJob(Long cleanupId, Long jobId) {
        cleanupRepository.findByIdForUpdate(cleanupId)
                .filter(HomeCleanup::isProcessing)
                .ifPresent(cleanup -> cleanup.registered(jobId));
    }

    /** @param sizeBytes 삭제 직전에 잰 홈 크기. 모르면 null
     * @return 이번 호출로 끝난 시도. 이미 끝나 있었으면 비어 있다 — 알림이 두 번 나가지 않게 한다 */
    @Transactional
    public Optional<Target> complete(Long cleanupId, Long sizeBytes) {
        return settle(cleanupId, cleanup -> cleanup.complete(sizeBytes));
    }

    @Transactional
    public Optional<Target> fail(Long cleanupId, String failureCode) {
        return settle(cleanupId, cleanup -> cleanup.fail(failureCode));
    }

    private Optional<Target> settle(Long cleanupId, java.util.function.Consumer<HomeCleanup> transition) {
        return cleanupRepository.findByIdForUpdate(cleanupId)
                .filter(HomeCleanup::isProcessing)
                .map(cleanup -> {
                    transition.accept(cleanup);
                    return Target.of(cleanup);
                });
    }
}
