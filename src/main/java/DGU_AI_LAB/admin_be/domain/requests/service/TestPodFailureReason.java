package DGU_AI_LAB.admin_be.domain.requests.service;

import DGU_AI_LAB.admin_be.domain.requests.job.JobResults;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;

/** 신청 화면과 Slack에는 공개 가능한 고정 문구만 보낸다. 원격 오류 본문과 예외 메시지는 포함하지 않는다. */
final class TestPodFailureReason {
    private TestPodFailureReason() {}

    static String fromJob(String code) {
        if (code == null) return "Config Server의 Pod 생성 작업이 실패했습니다.";
        return switch (code) {
            case "USER_CONFIG_FETCH_FAILED", "USER_CONFIG_NOT_FOUND", "USER_CONFIG_INVALID_RESPONSE" ->
                    "Config Server가 Provi에서 신청 설정을 가져오지 못했습니다. (" + code + ")";
            case "NODE_SELECTION_FAILED", "PLACEMENT_NODE_EXCLUDED", "SELECTED_NODE_NOT_CANDIDATE" ->
                    "요청한 노드에 Pod를 배치할 수 없습니다. (" + code + ")";
            case "POD_CREATE_FAILED", "POD_READY_CHECK_FAILED", "POD_READY_TIMEOUT", "POD_NFS_ATTACH_FAILED" ->
                    "Pod 생성 또는 준비 확인에 실패했습니다. (" + code + ")";
            default -> "Config Server의 Pod 생성 작업이 실패했습니다.";
        };
    }

    static String fromRegistration(RuntimeException error) {
        if (JobResults.neverReachedServer(error)) return "Provi가 Config Server에 연결하지 못했습니다.";
        if (error instanceof BusinessException business) {
            return business.getErrorCode().getMessage();
        }
        return "Pod 생성 작업을 등록하지 못했습니다.";
    }
}
