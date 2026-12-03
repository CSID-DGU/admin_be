package DGU_AI_LAB.admin_be.domain.pod;

import DGU_AI_LAB.admin_be.domain.pod.entity.PodExternalPort;

import java.util.List;
import java.util.stream.Collectors;

public class PodPortUtils {

    /**
     * config-server가 Pod마다 더 여는 여유 포트의 용도. 사용자가 신청한 포트가 아니라서 안내 문구에는 적지 않는다
     * (컨테이너 안 번호가 외부 번호와 같아 필요할 때 쓰도록 열어 둔 것).
     */
    public static final String SPARE_PURPOSE = "spare";

    private PodPortUtils() {}

    public static boolean isSpare(String usagePurpose) {
        return SPARE_PURPOSE.equalsIgnoreCase(usagePurpose);
    }

    /** 전체 포트 목록을 "용도(포트번호), ..." 형식으로 반환. 없으면 "없음". */
    public static String formatPortSummary(List<PodExternalPort> ports) {
        if (ports == null) return "없음";
        List<PodExternalPort> shown = ports.stream().filter(p -> !isSpare(p.getUsagePurpose())).toList();
        if (shown.isEmpty()) return "없음";
        return shown.stream()
                .map(p -> p.getUsagePurpose() + "(" + p.getExternalPort() + ")")
                .collect(Collectors.joining(", "));
    }

    /** ssh/jupyter를 제외한 추가 포트만 포맷. 없으면 "없음". */
    public static String formatExtraPortSummary(List<PodExternalPort> ports) {
        if (ports == null) return "없음";
        return formatPortSummary(extraPorts(ports));
    }

    /** ssh/jupyter와 여유 포트를 제외한 추가 포트(사용자가 신청한 포트). */
    public static List<PodExternalPort> extraPorts(List<PodExternalPort> ports) {
        return ports.stream()
                .filter(p -> !"ssh".equalsIgnoreCase(p.getUsagePurpose())
                        && !"jupyter".equalsIgnoreCase(p.getUsagePurpose())
                        && !isSpare(p.getUsagePurpose()))
                .collect(Collectors.toList());
    }
}
