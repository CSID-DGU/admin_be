package DGU_AI_LAB.admin_be.domain.alarm.service;

import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO;
import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO.Level;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.util.AfterCommit;
import DGU_AI_LAB.admin_be.global.util.MessageUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * [Pod 로컬 디스크 경고] Pod의 홈 밖(/var/tmp, 직접 설치한 패키지 등) 사용량이 한도에 가까워지면 사용자에게
 * Slack DM과 메일로 알린다. 한도를 넘으면 Kubernetes가 Pod를 멈추고 홈 밖의 데이터를 지우므로, 그 전에 정리할
 * 시간을 주려는 것이다. 언제 보낼지(단계, 재알림 간격)는 사용량을 재는 config-server 점검 작업이 정한다 —
 * 여기서는 받은 값을 문구로 바꿔 보내기만 한다. 관리자 채널에는 긴급 및 긴급 해제만 기록한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PodDiskUsageNoticeService {

    private static final double GIB = 1024d * 1024 * 1024;

    private final RequestRepository requestRepository;
    private final MessageUtils messageUtils;
    private final AlarmService alarmService;

    /** @return 안내를 보내기로 했으면 true. 이미 끝난 신청이면 보내지 않고 false. */
    @Transactional(readOnly = true)
    public boolean notifyDiskUsage(String clusterId, Long requestId, PodDiskUsageNoticeDTO notice) {
        Request request = requestRepository.findById(requestId)
                .orElseThrow(() -> new BusinessException(ErrorCode.RESOURCE_NOT_FOUND));
        if (!DGU_AI_LAB.admin_be.global.cluster.ClusterId.canonical(clusterId).equals(request.getServerName())) {
            throw new BusinessException("호출한 클러스터와 신청의 클러스터가 다릅니다.", ErrorCode.INVALID_INPUT_VALUE);
        }
        if (!Status.activeStatuses().contains(request.getStatus())) {
            log.info("디스크 경고 생략 — 사용 중인 신청이 아님: requestId={}, status={}", requestId, request.getStatus());
            return false;
        }

        User user = request.getUser();
        String serverName = request.getServerName();
        Level current = notice.level();
        Level previous = notice.previousLevel();
        boolean normal = current == Level.NORMAL;
        boolean critical = current == Level.CRITICAL;
        boolean cleared = previous == Level.CRITICAL && !critical;
        String stage = current.label;
        if (previous != null && current != previous) {
            stage = previous.label + " → " + current.label;
        }
        if (cleared) stage = "긴급 해제 · " + stage;
        else if (normal) stage = "정상 복귀 · " + stage;
        else if (previous == Level.ALERT && current == Level.WARNING) stage = "경고 완화 · " + stage;
        String percent = Long.toString(Math.round(100d * notice.usedBytes() / notice.limitBytes()));
        String subject = messageUtils.get("notification.disk-usage.stage.subject", stage, percent);
        String lead = messageUtils.get("notification.disk-usage." +
                (normal ? "normal" : critical ? "critical" : "warning") + ".lead");
        String template = normal ? "notification.disk-usage.normal.body" : "notification.disk-usage.body";
        String body = messageUtils.getFor(serverName, template,
                user.getName(),                                             // {0}
                "[" + stage + "] " + lead,                                // {1}
                serverName,                                                 // {2}
                request.getNodeName() == null ? "-" : request.getNodeName(), // {3}
                request.getUbuntuUsername(),                                // {4}
                gib(notice.usedBytes()),                                    // {5}
                gib(notice.limitBytes()),                                   // {6}
                percent,                                    // {7}
                topDirs(notice.topDirs()));                                 // {8}

        String name = user.getName();
        String email = user.getEmail();
        String node = request.getNodeName();
        AfterCommit.run("디스크 안내(" + current + "), 요청 ID " + requestId, () -> {
            alarmService.notifyUser(name, email, subject, body, false);
            if (critical || cleared) {
                alarmService.recordLog("notification.disk-usage.admin", serverName, node, requestId, subject);
            }
        });
        return true;
    }

    private String topDirs(List<PodDiskUsageNoticeDTO.DirUsage> dirs) {
        if (dirs == null || dirs.isEmpty()) {
            return messageUtils.get("notification.disk-usage.top-dirs.none");
        }
        return dirs.stream()
                .map(d -> "  - " + d.path() + " : " + gib(d.bytes()) + "GB")
                .collect(Collectors.joining("\n"));
    }

    /** 문자열로 넘긴다 — MessageFormat에 숫자를 주면 1,234처럼 콤마가 붙는다. */
    private static String gib(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / GIB);
    }
}
