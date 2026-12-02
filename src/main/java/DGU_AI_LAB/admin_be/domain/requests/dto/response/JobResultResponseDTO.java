package DGU_AI_LAB.admin_be.domain.requests.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import DGU_AI_LAB.admin_be.domain.requests.entity.ProvisionApprovalIdentity;
import DGU_AI_LAB.admin_be.domain.requests.job.JobResults;
import java.util.List;
import java.util.Objects;

/**
 * 제안 시스템(v2.0) 작업 결과. phase는 none(등록 이력 없음) / START(대기·실행 중) / SUCCESS / FAIL /
 * UNKNOWN(결과 불명)이다.
 *
 * <p>result는 성공한 작업이 만든 자원이다. 동기 경로가 응답 본문으로 돌려주던 값(계정 uid/gid,
 * 컨테이너 이름·노드, 외부 포트)과 같아서 그대로 신청에 반영할 수 있다. 하루가 지나면 사라진다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JobResultResponseDTO(
        @JsonProperty("request_id") String requestId,
        String kind,
        @JsonProperty("job_id") Long jobId,
        String phase,
        @JsonProperty("error_code") String errorCode,
        @JsonProperty("updated_at") String updatedAt,
        Result result,
        String username,
        @JsonProperty("approval_identity") ProvisionApprovalIdentity approvalIdentity,
        @JsonProperty("retry_after_job_id") Long retryAfterJobId,
        @JsonProperty("approval_retry_safe") Boolean approvalRetrySafe
) {
    public JobResultResponseDTO(String requestId, String kind, Long jobId, String phase, String errorCode,
                                String updatedAt, Result result) {
        this(requestId, kind, jobId, phase, errorCode, updatedAt, result, null, null, null, null);
    }

    public boolean matchesApproval(Long id, String owner, ProvisionApprovalIdentity expected, Long generation) {
        if (!String.valueOf(id).equals(requestId) || !JobResults.KIND_PROVISION.equals(kind)
                || jobId == null || jobId <= 0 || !Objects.equals(generation, retryAfterJobId)
                || owner == null || !owner.equals(username)) return false;
        if (JobResults.PHASE_SUCCESS.equals(phase) && (result == null || result.uid() == null || result.gid() == null)) {
            return false;
        }
        if (expected == null) return approvalIdentity == null;
        if (!expected.equals(approvalIdentity)) return false;
        return !JobResults.PHASE_SUCCESS.equals(phase)
                || (expected.expectedUid().equals(result.uid()) && expected.expectedGid().equals(result.gid()));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(
            Long uid,
            Long gid,
            @JsonProperty("pod_name") String podName,
            String node,
            List<CreatePodResponseDTO.PortInfo> ports,
            // 마이그레이션 작업만: migrated / skipped, 건너뛴 이유, 옮긴 노드, 기존 Pod와 그 정리 실패 여부
            String status,
            String reason,
            @JsonProperty("from_node") String fromNode,
            @JsonProperty("to_node") String toNode,
            @JsonProperty("old_pod_name") String oldPodName,
            @JsonProperty("old_pod_cleanup") String oldPodCleanup,
            // 생성 작업만: 계정에 넣은 보조 그룹과 그 gid. 승인 대기 그룹(gid 없이 보낸 그룹)은 작업이 발급한 gid 를
            // 여기서 받아 채운다.
            List<GroupResult> groups,
            // 마이그레이션 작업만: 이미지를 바꿔 다시 만들었다면 새 Pod가 쓴 이미지(name:version)
            String image,
            // 홈 삭제 작업만: 지우기 직전에 잰 홈 폴더 크기(바이트). 못 쟀거나 이미 없던 홈이면 null
            @JsonProperty("size_bytes") Long sizeBytes
    ) {
        /** 홈 크기가 없는 작업 결과. */
        public Result(Long uid, Long gid, String podName, String node, List<CreatePodResponseDTO.PortInfo> ports,
                      String status, String reason, String fromNode, String toNode, String oldPodName,
                      String oldPodCleanup, List<GroupResult> groups, String image) {
            this(uid, gid, podName, node, ports, status, reason, fromNode, toNode, oldPodName, oldPodCleanup,
                    groups, image, null);
        }

        /** 생성 작업 결과. */
        public Result(Long uid, Long gid, String podName, String node, List<CreatePodResponseDTO.PortInfo> ports) {
            this(uid, gid, podName, node, ports, null, null, null, null, null, null, null, null, null);
        }

        /** 그룹 결과가 없는 작업 결과(마이그레이션 등). */
        public Result(Long uid, Long gid, String podName, String node, List<CreatePodResponseDTO.PortInfo> ports,
                      String status, String reason, String fromNode, String toNode, String oldPodName,
                      String oldPodCleanup) {
            this(uid, gid, podName, node, ports, status, reason, fromNode, toNode, oldPodName, oldPodCleanup, null, null, null);
        }

        /** 이미지 없이 그룹 결과까지 있는 작업 결과(생성). */
        public Result(Long uid, Long gid, String podName, String node, List<CreatePodResponseDTO.PortInfo> ports,
                      String status, String reason, String fromNode, String toNode, String oldPodName,
                      String oldPodCleanup, List<GroupResult> groups) {
            this(uid, gid, podName, node, ports, status, reason, fromNode, toNode, oldPodName, oldPodCleanup, groups, null, null);
        }

        public boolean isMigrated() {
            return "migrated".equals(status);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GroupResult(String name, Long gid) {}
}
