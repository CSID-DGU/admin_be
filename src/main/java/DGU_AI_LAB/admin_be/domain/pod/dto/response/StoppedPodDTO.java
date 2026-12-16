package DGU_AI_LAB.admin_be.domain.pod.dto.response;

import io.fabric8.kubernetes.api.model.ContainerStateTerminated;
import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodCondition;
import io.fabric8.kubernetes.api.model.PodStatus;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 멈춰서 스스로 돌아오지 않는 Pod. 사용자 Pod는 재시작 정책이 Never라 Failed/Succeeded에 들어가면
 * 누가 다시 만들기 전까지 그대로 남는다.
 *
 * @param reason     멈춘 사유(OOMKilled, Evicted, Error 등). 알 수 없으면 Pod 단계
 * @param exitCode   컨테이너 종료 코드. 컨테이너가 뜨기 전에 멈췄으면 null
 * @param finishedAt 컨테이너 종료 시각(RFC 3339). 없으면 null
 * @param evictionCause 퇴출(Evicted)이면 kubelet이 남긴 문장으로 가른 원인, 아니면 null
 */
public record StoppedPodDTO(String name, String nodeName, String reason, Integer exitCode, String finishedAt,
                            EvictionCause evictionCause) {

    private static final Set<String> STOPPED_PHASES = Set.of("Failed", "Succeeded");
    private static final String EVICTED = "Evicted";

    /**
     * 퇴출 원인. 어느 쪽이든 kubelet이 컨테이너를 지워 홈 밖의 데이터와 설치한 내용은 남지 않지만, 사용자에게
     * 할 안내가 다르다 — Pod 한도 초과는 사용자가 홈 밖에 쌓은 데이터 탓이고, 노드 부족은 다른 Pod와 나눠 쓰는
     * 노드 자원 탓이다.
     */
    public enum EvictionCause {
        /** Pod·컨테이너의 ephemeral-storage 한도나 emptyDir 한도를 넘었다. */
        POD_DISK_LIMIT,
        /** 노드 메모리가 evictionHard 기준 아래로 내려가 보장량(request)보다 많이 쓰던 Pod부터 밀려났다. */
        NODE_MEMORY,
        /** 노드 디스크(용량·inode)가 부족했다. */
        NODE_DISK,
        /** 문장이 없거나 위에 해당하지 않는다(PID 부족, API로 한 퇴출 등). */
        OTHER;

        // kubelet pkg/kubelet/eviction/helpers.go의 문장 형식. 노드 부족은 "The node was low on resource: <자원>. "
        static EvictionCause fromMessage(String message) {
            if (message == null) {
                return OTHER;
            }
            if (message.contains("ephemeral local storage usage exceeds")
                    || message.contains("exceeded its local ephemeral storage limit")
                    || message.contains("Usage of EmptyDir volume")) {
                return POD_DISK_LIMIT;
            }
            if (message.contains("low on resource: memory")) {
                return NODE_MEMORY;
            }
            if (message.contains("low on resource: ephemeral-storage") || message.contains("low on resource: inodes")) {
                return NODE_DISK;
            }
            return OTHER;
        }
    }

    public StoppedPodDTO(String name, String nodeName, String reason, Integer exitCode, String finishedAt) {
        this(name, nodeName, reason, exitCode, finishedAt, null);
    }

    public static Optional<StoppedPodDTO> from(Pod pod) {
        PodStatus status = pod.getStatus();
        if (status == null || !STOPPED_PHASES.contains(status.getPhase())) {
            return Optional.empty();
        }
        Optional<ContainerStateTerminated> terminated = Optional.ofNullable(status.getContainerStatuses())
                .orElse(List.of()).stream()
                .map(ContainerStatus::getState)
                .filter(Objects::nonNull)
                .map(state -> state.getTerminated())
                .filter(Objects::nonNull)
                .findFirst();
        // 축출(Evicted)처럼 Pod 전체에 붙는 사유가 컨테이너 사유보다 원인에 가깝다.
        String reason = status.getReason() != null ? status.getReason()
                : terminated.map(ContainerStateTerminated::getReason).orElse(status.getPhase());
        return Optional.of(new StoppedPodDTO(
                pod.getMetadata().getName(),
                pod.getSpec() != null ? pod.getSpec().getNodeName() : null,
                reason,
                terminated.map(ContainerStateTerminated::getExitCode).orElse(null),
                terminated.map(ContainerStateTerminated::getFinishedAt).orElseGet(() -> disruptedAt(status)),
                EVICTED.equals(reason) ? EvictionCause.fromMessage(status.getMessage()) : null));
    }

    /** 컨테이너 종료 기록이 없으면(퇴출로 컨테이너가 지워진 경우 등) kubelet이 퇴출할 때 붙인 조건의 시각을 쓴다. */
    private static String disruptedAt(PodStatus status) {
        return Optional.ofNullable(status.getConditions()).orElse(List.of()).stream()
                .filter(condition -> "DisruptionTarget".equals(condition.getType()))
                .map(PodCondition::getLastTransitionTime)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }
}
