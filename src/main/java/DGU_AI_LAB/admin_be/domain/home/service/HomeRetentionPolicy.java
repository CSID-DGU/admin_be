package DGU_AI_LAB.admin_be.domain.home.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 사용이 끝난 계정의 홈을 얼마나 두는가. 사용자에게 알리는 날과 실제로 지우는 날이 다르다 — 알린 날보다 늦게 지워,
 * 알린 날 직전에 다시 신청한 사용자의 승인이 끝날 여유를 둔다.
 */
@Component
public class HomeRetentionPolicy {

    /** 마지막 컨테이너가 끝난 뒤 이만큼 지나면 지운다고 사용자에게 알린다. */
    @Value("${home-retention.announced-days:30}")
    private int announcedDays = 30;

    /** 마지막 컨테이너가 끝난 뒤 실제로 지우기까지의 기간. 실험 스택에서만 짧은 값을 넣는다. */
    @Value("${home-retention.delete-days:40}")
    private int deleteDays = 40;

    // LAB은 기존 홈을 소급 삭제하지 않도록 활성화와 최초 종료일을 모두 명시해야 한다.
    @Value("${home-retention.lab-enabled:false}")
    private boolean labEnabled;
    @Value("${home-retention.lab-ended-on-or-after:}")
    private String labEndedOnOrAfter = "";

    public java.util.List<String> enabledClusters() {
        return labEnabled ? java.util.List.of("FARM", "LAB") : java.util.List.of("FARM");
    }

    public boolean eligible(String cluster, LocalDate endedOn) {
        String id = DGU_AI_LAB.admin_be.global.cluster.ClusterId.canonical(cluster);
        return id.equals("FARM") || (labEnabled && !labEndedOnOrAfter.isBlank()
                && !endedOn.isBefore(LocalDate.parse(labEndedOnOrAfter)));
    }

    /** 알린 날보다 먼저 지우는 설정이면 기동하지 않는다 — 사용자가 안내받은 날 전에 홈이 사라진다. */
    @PostConstruct
    void validate() {
        if (labEnabled) {
            if (labEndedOnOrAfter.isBlank()) throw new IllegalStateException("LAB 홈 정리 최초 종료일을 지정해야 합니다.");
            LocalDate.parse(labEndedOnOrAfter);
        }
        if (announcedDays < 0 || deleteDays < announcedDays) {
            throw new IllegalStateException("home-retention.delete-days(" + deleteDays
                    + ")는 home-retention.announced-days(" + announcedDays + ") 이상이어야 한다");
        }
    }

    public int announcedDays() {
        return announcedDays;
    }

    /** 그날 컨테이너가 끝나면 사용자에게 알릴 삭제일. */
    public LocalDate announcedDeletionDate(LocalDate containerEndDate) {
        return containerEndDate.plusDays(announcedDays);
    }

    /** 안내한 삭제일이 {@code announcedDeletionDate}인 계정의 마지막 컨테이너가 끝난 날. */
    public LocalDate containerEndDateFor(LocalDate announcedDeletionDate) {
        return announcedDeletionDate.minusDays(announcedDays);
    }

    /** 마지막 컨테이너가 이 시각보다 먼저 끝난 계정의 홈은 지울 수 있다. */
    public LocalDateTime deletableEndedBefore(LocalDateTime now) {
        return now.minusDays(deleteDays);
    }
}
