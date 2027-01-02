package DGU_AI_LAB.admin_be.domain.alarm.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;

@Schema(description = "Pod 로컬 디스크(홈 밖) 사용량 경고 요청. config-server 점검 작업이 보낸다")
public record PodDiskUsageNoticeDTO(
        @NotNull
        @Schema(description = "경고 단계", example = "WARNING")
        Level level,

        @NotNull @PositiveOrZero
        @Schema(description = "지금 사용량(바이트)", example = "37580963840")
        Long usedBytes,

        @NotNull @Positive
        @Schema(description = "Pod 한도(바이트). 넘으면 Pod가 멈춘다", example = "53687091200")
        Long limitBytes,

        @Size(max = 10)
        @Schema(description = "많이 쓰는 폴더(큰 것부터)")
        List<@Valid DirUsage> topDirs,

        @Schema(description = "직전 단계. 최초 경고와 기존 점검기는 생략 가능")
        Level previousLevel
) {
    // 기존 점검기의 WARNING(70%)과 호환한다.
    public enum Level {
        NORMAL("정상"), WARNING("주의"), ALERT("경고"), CRITICAL("긴급");

        public final String label;
        Level(String label) { this.label = label; }
    }

    public record DirUsage(
            @NotBlank @Size(max = 300) String path,
            @PositiveOrZero long bytes
    ) {}
}
