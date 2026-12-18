package DGU_AI_LAB.admin_be.domain.alarm.controller;

import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO;
import DGU_AI_LAB.admin_be.domain.alarm.service.PodDiskUsageNoticeService;
import DGU_AI_LAB.admin_be.global.common.SuccessResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestAttribute;
import DGU_AI_LAB.admin_be.global.auth.InternalTokenFilter;

import java.util.Map;

@Tag(name = "0. 내부 전용 API", description = "인프라·Config 서버 전용 내부 API (X-Internal-Token 필요)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/internal")
public class InternalPodNoticeController {

    private final PodDiskUsageNoticeService podDiskUsageNoticeService;

    @Operation(
            summary = "Pod 로컬 디스크 사용량 경고",
            description = "config-server 점검 작업이 호출. 신청한 사용자에게 Slack DM과 메일로 홈 밖 디스크 사용량이 " +
                    "한도에 가깝다고 알린다. 끝난 신청이면 보내지 않고 sent=false를 돌려준다. X-Internal-Token 헤더가 필요하다."
    )
    @ApiResponse(responseCode = "200", description = "처리함(sent로 발송 여부)")
    @ApiResponse(responseCode = "404", description = "신청이 없음")
    @PostMapping("/requests/{requestId}/notices/disk-usage")
    public ResponseEntity<SuccessResponse<?>> notifyDiskUsage(
            @RequestAttribute(InternalTokenFilter.VERIFIED_CLUSTER_ATTRIBUTE) String clusterId,
            @PathVariable Long requestId,
            @RequestBody @Valid PodDiskUsageNoticeDTO dto
    ) {
        boolean sent = podDiskUsageNoticeService.notifyDiskUsage(clusterId, requestId, dto);
        return SuccessResponse.ok(Map.of("sent", sent));
    }
}
