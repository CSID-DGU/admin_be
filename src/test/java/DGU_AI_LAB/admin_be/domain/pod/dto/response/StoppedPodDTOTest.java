package DGU_AI_LAB.admin_be.domain.pod.dto.response;

import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO.EvictionCause;
import io.fabric8.kubernetes.api.model.ContainerStateBuilder;
import io.fabric8.kubernetes.api.model.ContainerStateTerminatedBuilder;
import io.fabric8.kubernetes.api.model.ContainerStatusBuilder;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("StoppedPodDTO")
class StoppedPodDTOTest {

    private static Pod stopped(String reason, String message) {
        return new PodBuilder()
                .withMetadata(new ObjectMetaBuilder().withName("ailab-a-1").build())
                .withNewSpec().withNodeName("lab10").endSpec()
                .withNewStatus().withPhase("Failed").withReason(reason).withMessage(message)
                    .addToContainerStatuses(new ContainerStatusBuilder()
                            .withState(new ContainerStateBuilder()
                                    .withTerminated(new ContainerStateTerminatedBuilder()
                                            .withReason("ContainerStatusUnknown").withExitCode(137).build())
                                    .build())
                            .build())
                .endStatus()
                .build();
    }

    // 문장은 kubelet pkg/kubelet/eviction/helpers.go 형식을 그대로 옮겼다.
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Pod ephemeral local storage usage exceeds the total limit of containers 50Gi. |POD_DISK_LIMIT",
            "Container shell exceeded its local ephemeral storage limit \"50Gi\". |POD_DISK_LIMIT",
            "Usage of EmptyDir volume \"scratch\" exceeds the limit \"10Gi\". |POD_DISK_LIMIT",
            "The node was low on resource: memory. Threshold quantity: 50Gi, available: 40Gi. Container shell was using 130Gi, request is 32Gi, has larger consumption of memory. |NODE_MEMORY",
            "The node was low on resource: ephemeral-storage. Threshold quantity: 10%, available: 5%. |NODE_DISK",
            "The node was low on resource: inodes. |NODE_DISK",
            "The node was low on resource: pids. |OTHER",
    })
    @DisplayName("퇴출이면 kubelet 문장으로 원인을 가른다")
    void classifiesEviction(String message, EvictionCause expected) {
        StoppedPodDTO dto = StoppedPodDTO.from(stopped("Evicted", message)).orElseThrow();

        assertThat(dto.reason()).isEqualTo("Evicted");
        assertThat(dto.evictionCause()).isEqualTo(expected);
    }

    @Test
    @DisplayName("문장이 없는 퇴출은 OTHER")
    void evictionWithoutMessage() {
        assertThat(StoppedPodDTO.from(stopped("Evicted", null)).orElseThrow().evictionCause())
                .isEqualTo(EvictionCause.OTHER);
    }

    @Test
    @DisplayName("퇴출이 아니면 원인을 비운다")
    void notEvicted() {
        assertThat(StoppedPodDTO.from(stopped(null, null)).orElseThrow().evictionCause()).isNull();
    }
}
