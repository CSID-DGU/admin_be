package DGU_AI_LAB.admin_be.domain.pod;

import DGU_AI_LAB.admin_be.domain.pod.entity.PodExternalPort;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PodPortUtilsSpareTest {

    private static PodExternalPort port(String purpose, int internal, int external) {
        return PodExternalPort.builder().usagePurpose(purpose).internalPort(internal).externalPort(external).build();
    }

    private static final List<PodExternalPort> PORTS = List.of(
            port("ssh", 22, 9401), port("jupyter", 8888, 9402),
            port("spare", 9403, 9403), port("spare", 9404, 9404));

    @Test
    void 여유_포트는_안내_문구에_적지_않는다() {
        assertThat(PodPortUtils.formatPortSummary(PORTS)).isEqualTo("ssh(9401), jupyter(9402)");
        assertThat(PodPortUtils.formatExtraPortSummary(PORTS)).isEqualTo("없음");
        assertThat(PodPortUtils.extraPorts(PORTS)).isEmpty();
    }

    @Test
    void 신청한_추가_포트는_그대로_적는다() {
        List<PodExternalPort> ports = List.of(port("ssh", 22, 9401), port("custom", 8000, 9405), port("SPARE", 9406, 9406));
        assertThat(PodPortUtils.formatExtraPortSummary(ports)).isEqualTo("custom(9405)");
        assertThat(PodPortUtils.formatPortSummary(List.of(port("spare", 1, 1)))).isEqualTo("없음");
    }
}
