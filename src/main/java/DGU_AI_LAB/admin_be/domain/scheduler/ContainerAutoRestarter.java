package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO;
import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO.EvictionCause;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RestartPodRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.service.ContainerAutoRestartLedger;
import DGU_AI_LAB.admin_be.domain.requests.service.PodMigrationService;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.global.util.MessageUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * 멈춘 사용자 컨테이너를 같은 노드에서 자동으로 다시 만든다. 사용자 Pod는 재시작 정책이 Never라 스스로 다시 뜨지 않는다.
 *
 * <ul>
 *   <li>메모리 초과(OOMKilled): 컨테이너 기록이 남아 있어 설치한 내용을 이어 붙여 다시 만든다.</li>
 *   <li>홈 밖 디스크 한도 초과·노드 메모리 부족으로 퇴출: kubelet이 이미 컨테이너를 지워 이어 붙일 변경분이 없다.
 *       신청에 묶인 이미지로 처음 상태로 다시 만든다.</li>
 *   <li>그 밖(노드 디스크 부족, 원인 불명 퇴출, 오류 종료 등): 자동으로 하지 않고 관리자 알림만 남긴다.</li>
 * </ul>
 *
 * <p>이미 멈춘 컨테이너라 끊을 작업이 없어 #146(진행 중인 작업을 끊는 자동 재시작은 하지 않음)과 부딪히지 않는다.
 * 재시작은 관리자가 하는 재시작과 같은 경로(PodMigrationService.startRestart)를 쓰므로 끝나면 새 접속 포트 안내 메일이
 * 그대로 나간다. 여기서는 시작할 때 사용자에게 왜 다시 만드는지와 무엇이 남는지를 알린다.
 */
@Slf4j
@Component
public class ContainerAutoRestarter {

    static final String STARTED = "notification.admin.container.auto-restart.started";
    static final String SKIPPED = "notification.admin.container.auto-restart.skipped";
    static final String START_FAILED = "notification.admin.container.auto-restart.start-failed";

    /** 자동 재시작 방식과 사용자 안내 문구 종류. */
    enum Plan {
        KEEP_CHANGES(true, "oom"),
        RESET_DISK_LIMIT(false, "disk-limit"),
        RESET_NODE_MEMORY(false, "node-memory");

        final boolean keepChanges;
        final String messageKey;

        Plan(boolean keepChanges, String messageKey) {
            this.keepChanges = keepChanges;
            this.messageKey = messageKey;
        }
    }

    private final PodMigrationService podMigrationService;
    private final ContainerAutoRestartLedger ledger;
    private final AlarmService alarmService;
    private final MessageUtils messageUtils;
    private final Clock clock;

    @Value("${containers.auto-restart.enabled:true}")
    private boolean enabled = true;

    // 이보다 오래 멈춰 있던 Pod는 자동으로 다시 만들지 않는다. 감시기의 알림 중복 기록은 메모리에만 있어 admin_be를
    // 다시 띄우면 오래전에 멈춘 Pod도 다시 보인다 — 그때 한꺼번에 다시 만들지 않게 한다.
    @Value("${containers.auto-restart.max-stopped-age-minutes:60}")
    private long maxStoppedAgeMinutes = 60;

    @Autowired
    public ContainerAutoRestarter(PodMigrationService podMigrationService, ContainerAutoRestartLedger ledger,
                                  AlarmService alarmService, MessageUtils messageUtils) {
        this(podMigrationService, ledger, alarmService, messageUtils, Clock.systemUTC());
    }

    ContainerAutoRestarter(PodMigrationService podMigrationService, ContainerAutoRestartLedger ledger,
                           AlarmService alarmService, MessageUtils messageUtils, Clock clock) {
        this.podMigrationService = podMigrationService;
        this.ledger = ledger;
        this.alarmService = alarmService;
        this.messageUtils = messageUtils;
        this.clock = clock;
    }

    static Optional<Plan> planFor(StoppedPodDTO pod) {
        if ("OOMKilled".equals(pod.reason())) {
            return Optional.of(Plan.KEEP_CHANGES);
        }
        if (pod.evictionCause() == EvictionCause.POD_DISK_LIMIT) {
            return Optional.of(Plan.RESET_DISK_LIMIT);
        }
        if (pod.evictionCause() == EvictionCause.NODE_MEMORY) {
            return Optional.of(Plan.RESET_NODE_MEMORY);
        }
        return Optional.empty();
    }

    /** 감시기가 멈춘 Pod를 처음 봤을 때 부른다. 예외를 밖으로 내지 않는다. */
    public void handle(Request request, StoppedPodDTO pod) {
        if (!enabled) {
            return;
        }
        Optional<Plan> found = planFor(pod);
        if (found.isEmpty()) {
            return;
        }
        Plan plan = found.get();
        Long requestId = request.getRequestId();
        String username = request.getUbuntuUsername();
        try {
            String tooOld = tooOldReason(pod);
            if (tooOld != null) {
                alarmService.alertNeedsAction(SKIPPED, requestId, username, tooOld);
                return;
            }
            if (!ledger.tryReserve(requestId)) {
                alarmService.alertNeedsAction(SKIPPED, requestId, username,
                        messageUtils.get("notification.admin.container.auto-restart.skipped.recent"));
                return;
            }
            try {
                podMigrationService.startRestart(requestId, new RestartPodRequestDTO(plan.keepChanges, null));
            } catch (Exception e) {
                ledger.release(requestId);
                log.warn("자동 재시작을 시작하지 못함: requestId={}, pod={}", requestId, pod.name(), e);
                alarmService.alertNeedsAction(START_FAILED, requestId, username,
                        e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
                return;
            }
            log.info("자동 재시작 시작: requestId={}, pod={}, keepChanges={}", requestId, pod.name(), plan.keepChanges);
            alarmService.recordLog(STARTED, requestId, username,
                    messageUtils.get("notification.admin.container.auto-restart.mode." + plan.messageKey),
                    pod.nodeName() != null ? pod.nodeName() : "-", pod.name());
            notifyUser(request, plan);
        } catch (Exception e) {
            log.error("자동 재시작 처리 중 오류: requestId={}, pod={}", requestId, pod.name(), e);
        }
    }

    /** 멈춘 지 오래됐거나 언제 멈췄는지 모르면 그 이유, 아니면 null. */
    private String tooOldReason(StoppedPodDTO pod) {
        if (pod.finishedAt() == null) {
            return messageUtils.get("notification.admin.container.auto-restart.skipped.unknown-time");
        }
        Instant finished;
        try {
            finished = OffsetDateTime.parse(pod.finishedAt()).toInstant();
        } catch (Exception e) {
            return messageUtils.get("notification.admin.container.auto-restart.skipped.unknown-time");
        }
        if (Duration.between(finished, clock.instant()).toMinutes() > maxStoppedAgeMinutes) {
            return messageUtils.get("notification.admin.container.auto-restart.skipped.too-old", maxStoppedAgeMinutes);
        }
        return null;
    }

    private void notifyUser(Request request, Plan plan) {
        User user = request.getUser();
        String serverName = request.getServerName();
        String subject = messageUtils.get("notification.container.auto-restart.subject", serverName);
        String body = messageUtils.getFor(serverName, "notification.container.auto-restart.body",
                user.getName(),                                                          // {0}
                serverName,                                                              // {1}
                request.getNodeName() == null ? "-" : request.getNodeName(),            // {2}
                request.getUbuntuUsername(),                                             // {3}
                messageUtils.get("notification.container.auto-restart.cause." + plan.messageKey),  // {4}
                messageUtils.get("notification.container.auto-restart.kept." + plan.messageKey));  // {5}
        alarmService.notifyUser(user.getName(), user.getEmail(), subject, body);
    }
}
