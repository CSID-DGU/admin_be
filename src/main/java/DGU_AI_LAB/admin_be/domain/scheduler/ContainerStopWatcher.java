package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO;
import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO.EvictionCause;
import DGU_AI_LAB.admin_be.domain.pod.service.PodStatusCache;
import DGU_AI_LAB.admin_be.domain.pod.service.PodStatusSnapshot.ClusterStoppedPod;
import DGU_AI_LAB.admin_be.domain.pod.service.PodStatusSnapshot.PodKey;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.global.alert.AlertDeduplicator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 승인 완료된 신청의 컨테이너가 멈추면(메모리 초과 등) 관리자에게 알리고, 원인에 따라 같은 노드에서 자동으로 다시
 * 만든다({@link ContainerAutoRestarter}). 사용자 Pod는 스스로 다시 뜨지 않아, 알리지 않으면 관리자 화면을 직접 열기
 * 전까지 아무도 모른다.
 *
 * <p>Pod 목록은 매 바퀴 한 번 읽어 {@link PodStatusCache}에 넣는다 — 관리자 화면의 컨테이너 상태와 "마지막 확인"
 * 시각이 이 값이다.
 *
 * <p>알림은 Pod마다 한 번이다. 재시작하면 Pod 이름이 바뀌므로 새 컨테이너가 또 멈추면 다시 알린다.
 * Pod가 아예 없는 신청은 다루지 않는다 — 기록과 실제의 어긋남 판정은 이 서비스의 몫이 아니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ContainerStopWatcher {

    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM/dd HH:mm");
    private static final Map<String, String> REASON_LABELS = Map.of(
            "OOMKilled", "메모리 초과(OOMKilled)",
            "Evicted", "노드에서 밀려남(Evicted)");
    // 퇴출이면 원인에 따라 다르게 적는다. 어느 쪽이든 컨테이너가 지워져 "설치한 내용 유지" 재시작은 되지 않는다.
    private static final Map<EvictionCause, String> EVICTION_LABELS = Map.of(
            EvictionCause.POD_DISK_LIMIT, "홈 밖 디스크 한도 초과로 밀려남(Evicted) — 홈 밖 데이터·설치한 내용 삭제됨, 초기화 재시작만 가능",
            EvictionCause.NODE_MEMORY, "노드 메모리 부족으로 밀려남(Evicted) — 설치한 내용 삭제됨, 초기화 재시작만 가능",
            EvictionCause.NODE_DISK, "노드 디스크 부족으로 밀려남(Evicted) — 설치한 내용 삭제됨, 초기화 재시작만 가능");

    private final PodStatusCache podStatusCache;
    private final RequestRepository requestRepository;
    private final AlertDeduplicator alertDeduplicator;
    private final AlarmService alarmService;
    private final ContainerAutoRestarter autoRestarter;

    @Scheduled(fixedDelayString = "${containers.stop-watch.poll-ms:300000}")
    public void watchStoppedContainers() {
        List<ClusterStoppedPod> stopped;
        try {
            stopped = podStatusCache.refresh().stopped();
        } catch (Exception e) {
            // 조회 실패는 PodQueryService가 남긴다. 다음 바퀴에 다시 본다.
            return;
        }
        if (stopped.isEmpty()) {
            return;
        }
        Map<PodKey, Request> requestByPod = requestRepository
                .findAllByStatusInWithAssociations(List.of(Status.FULFILLED)).stream()
                .filter(request -> request.getPodName() != null)
                .collect(Collectors.toMap(
                        request -> new PodKey(request.getServerName(), request.getPodName()),
                        Function.identity(), (first, second) -> first));
        for (ClusterStoppedPod stoppedPod : stopped) {
            StoppedPodDTO pod = stoppedPod.pod();
            Request request = requestByPod.get(new PodKey(stoppedPod.clusterId(), pod.name()));
            if (request != null) {
                alertOnce(request, pod);
            }
        }
    }

    private void alertOnce(Request request, StoppedPodDTO pod) {
        if (!alertDeduplicator.firstOccurrenceWhileItLasts(
                "container-stopped:" + request.getRequestId() + ":" + pod.name())) {
            return;
        }
        log.warn("컨테이너가 멈춤: requestId={}, pod={}, reason={}, exitCode={}",
                request.getRequestId(), pod.name(), pod.reason(), pod.exitCode());
        alarmService.alertNeedsAction("notification.admin.container.stopped",
                request.getRequestId(), request.getUbuntuUsername(),
                request.getServerName(),
                reasonLabel(pod),
                pod.exitCode() != null ? pod.exitCode().toString() : "-",
                formatTime(pod.finishedAt()),
                pod.nodeName() != null ? pod.nodeName() : "-", pod.name());
        // 알림과 같은 한 번만 — 같은 Pod를 거듭 다시 만들려 하지 않는다.
        autoRestarter.handle(request, pod);
    }

    private static String reasonLabel(StoppedPodDTO pod) {
        String byCause = pod.evictionCause() != null ? EVICTION_LABELS.get(pod.evictionCause()) : null;
        return byCause != null ? byCause : REASON_LABELS.getOrDefault(pod.reason(), pod.reason());
    }

    private static String formatTime(String finishedAt) {
        if (finishedAt == null) {
            return "-";
        }
        try {
            return OffsetDateTime.parse(finishedAt).atZoneSameInstant(ZONE).format(TIME_FORMAT);
        } catch (Exception e) {
            return finishedAt;
        }
    }
}
