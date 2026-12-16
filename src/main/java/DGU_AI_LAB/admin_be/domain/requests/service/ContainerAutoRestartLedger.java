package DGU_AI_LAB.admin_be.domain.requests.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 자동 재시작 기록. 같은 신청을 짧은 간격으로 거듭 다시 만들지 않게 마지막 자동 재시작 시각을 두고, 진행 중인
 * 자동 재시작이 실패하면 처리 기록이 아니라 관리자 조치 알림으로 올릴 수 있게 진행 중인 신청을 둔다.
 *
 * <p>메모리에만 둔다. admin_be가 다시 뜨면 잊으므로 재배포 직후에는 같은 신청을 한 번 더 자동으로 다시 만들 수 있다 —
 * 멈춘 지 오래된 Pod는 감시기가 따로 거르므로(ContainerAutoRestarter) 재배포 때 오래된 Pod가 한꺼번에 다시 만들어지지는 않는다.
 */
@Component
public class ContainerAutoRestartLedger {

    private final Map<Long, Instant> lastStarted = new ConcurrentHashMap<>();
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final Clock clock;

    @Value("${containers.auto-restart.min-interval-hours:24}")
    private long minIntervalHours = 24;

    public ContainerAutoRestartLedger() {
        this(Clock.systemUTC());
    }

    ContainerAutoRestartLedger(Clock clock) {
        this.clock = clock;
    }

    /** 마지막 자동 재시작에서 최소 간격이 지났으면 지금 시각으로 잡고 true. 아니면 그대로 두고 false. */
    public synchronized boolean tryReserve(Long requestId) {
        Instant now = clock.instant();
        Instant last = lastStarted.get(requestId);
        if (last != null && Duration.between(last, now).compareTo(Duration.ofHours(minIntervalHours)) < 0) {
            return false;
        }
        lastStarted.put(requestId, now);
        running.add(requestId);
        return true;
    }

    /** 작업을 시작하지도 못했다. 잡아 둔 시각을 풀어 다음 기회에 다시 할 수 있게 한다. */
    public synchronized void release(Long requestId) {
        lastStarted.remove(requestId);
        running.remove(requestId);
    }

    /** 신청의 재시작 작업이 끝났다. 그것이 자동 재시작이었으면 true. */
    public boolean finish(Long requestId) {
        return running.remove(requestId);
    }

    long minIntervalHours() {
        return minIntervalHours;
    }
}
