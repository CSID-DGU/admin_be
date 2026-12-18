package DGU_AI_LAB.admin_be.domain.requests.job;

import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApprovalRequestDTO.ExistingHome;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.GroupChangeRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.PasswordChangeRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.ProvisionRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RevokeRegisterRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.UserCreationRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobStepsResponseDTO;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.cluster.ClusterClientRegistry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.test.scheduler.VirtualTimeScheduler;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ConfigServerJobClient")
class ConfigServerJobClientTest {

    private static final String CLUSTER_ID = "FARM";

    @Mock private ClusterClientRegistry clients;
    @Mock private WebClient configWebClient;
    @Mock private WebClient.RequestBodyUriSpec postUriSpec;
    @Mock private WebClient.RequestBodySpec postBodySpec;
    @Mock private WebClient.RequestHeadersSpec<?> postHeadersSpec;
    @Mock private WebClient.RequestHeadersUriSpec<?> getUriSpec;
    @Mock private WebClient.RequestHeadersSpec<?> getHeadersSpec;
    @Mock private WebClient.ResponseSpec responseSpec;

    private ConfigServerJobClient service;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        service = new ConfigServerJobClient(clients);
        when(clients.configWebClient(CLUSTER_ID)).thenReturn(configWebClient);

        when(configWebClient.post()).thenReturn(postUriSpec);
        when(postUriSpec.uri(anyString())).thenReturn(postBodySpec);
        doReturn(postHeadersSpec).when(postBodySpec).bodyValue(any());
        doReturn(responseSpec).when(postHeadersSpec).retrieve();

        doReturn(getUriSpec).when(configWebClient).get();
        doReturn(getHeadersSpec).when(getUriSpec).uri(anyString());
        doReturn(responseSpec).when(getHeadersSpec).retrieve();

        when(responseSpec.onStatus(any(), any())).thenReturn(responseSpec);
        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("status", "accepted")));
    }

    @Test
    @DisplayName("생성 작업은 /operations/provision으로 등록한다")
    void registersProvision() {
        ProvisionRegisterRequestDTO body = ProvisionRegisterRequestDTO.podOnly(41L, "exp-np-001");

        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("status", "accepted", "job_id", 3616)));

        assertThat(service.registerProvision(CLUSTER_ID, body)).isEqualTo(3616L);

        verify(clients).configWebClient(CLUSTER_ID);
        verify(postUriSpec).uri("/operations/provision");
        verify(postBodySpec).bodyValue(body);
    }

    @Test
    void requiresStrictRouteAndKeepsDistinctIdsForExistingHome() throws Exception {
        var identity = new ExistingHome(19006L, 19005L, "labmiggroup");
        var creation = new UserCreationRequestDTO(41L, "exp-np-001", "hash", "", "unused", false, List.of(), null);
        var body = ProvisionRegisterRequestDTO.withExistingHome(creation, identity, false);
        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("status", "accepted", "job_id", 5)));
        assertThat(service.registerProvision(CLUSTER_ID, body)).isEqualTo(5L);
        verify(postUriSpec).uri("/operations/provision/existing-home");
        verify(postUriSpec, never()).uri("/operations/provision");

        JsonNode json = objectMapper.valueToTree(body);
        assertThat(json.path("home_must_exist").asBoolean()).isTrue();
        assertThat(json.path("account").path("expected_uid").asLong()).isEqualTo(19006L);
        assertThat(json.path("account").path("expected_gid").asLong()).isEqualTo(19005L);
        assertThat(json.path("account").path("primary_group_name").asText()).isEqualTo("labmiggroup");

        JsonNode ordinary = objectMapper.valueToTree(ProvisionRegisterRequestDTO.withAccount(creation));
        assertThat(ordinary.has("home_must_exist")).isFalse();
        assertThat(ordinary.has("account_must_exist")).isFalse();
        assertThat(ordinary.path("account").has("expected_gid")).isFalse();
    }

    @Test
    @DisplayName("회수 작업은 /operations/revoke로 등록하고 작업 번호를 돌려준다")
    void registersRevoke() {
        RevokeRegisterRequestDTO body =
                new RevokeRegisterRequestDTO(41L, "ailab-exp-np-001-abcd", "exp-np-001", "farm2", true);
        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("status", "accepted", "job_id", 3617)));

        assertThat(service.registerRevoke(CLUSTER_ID, body, ErrorCode.POD_DELETION_FAILED)).isEqualTo(3617L);

        verify(postUriSpec).uri("/operations/revoke");
        verify(postBodySpec).bodyValue(body);
    }

    @Test
    @DisplayName("비밀번호 교체 작업은 /operations/password로 해시만 실어 등록하고 작업 번호를 돌려준다")
    void registersPasswordChange() {
        PasswordChangeRegisterRequestDTO body = new PasswordChangeRegisterRequestDTO(12L, "exp-np-001", "$6$salt$hash");
        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("status", "accepted", "job_id", 3618)));

        assertThat(service.registerPasswordChange(CLUSTER_ID, body)).isEqualTo(3618L);

        verify(postUriSpec).uri("/operations/password");
        verify(postBodySpec).bodyValue(body);
        JsonNode json = objectMapper.valueToTree(body);
        assertThat(json.get("request_id").asLong()).isEqualTo(12L);
        assertThat(json.get("username").asText()).isEqualTo("exp-np-001");
        assertThat(json.get("passwd_hash").asText()).isEqualTo("$6$salt$hash");
        assertThat(body.toString()).doesNotContain("$6$salt$hash");
    }

    @ParameterizedTest
    @CsvSource({"FARM", "LAB"})
    void guardedPasswordNeverFallsBackToLegacyRoute(String cluster) {
        when(clients.configWebClient(cluster)).thenReturn(configWebClient);
        var body = new PasswordChangeRegisterRequestDTO(13L, "test-user", "$6$new$hash", "$6$old$hash");
        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("job_id", 3619)));

        assertThat(service.registerPasswordChange(cluster, body)).isEqualTo(3619L);
        verify(clients).configWebClient(cluster);
        verify(postUriSpec).uri("/operations/password-tx");
        verify(postUriSpec, never()).uri("/operations/password");
        assertThat(objectMapper.valueToTree(body).get("expected_hash").asText()).isEqualTo("$6$old$hash");
        assertThat(body.toString()).doesNotContain("$6$new$hash", "$6$old$hash");

        var result = new JobResultResponseDTO("13", "password-tx", 3619L, "SUCCESS", null, null, null);
        when(responseSpec.bodyToMono(JobResultResponseDTO.class)).thenReturn(Mono.just(result));
        assertThat(service.getResult(cluster, "password-tx", 13L)).isEqualTo(result);
        verify(getUriSpec).uri("/operations/password-tx/13");
    }

    @Test
    @DisplayName("그룹 작업은 /operations/group으로 op에 맞는 값만 실어 등록하고 작업 번호를 돌려준다")
    void registersGroupChange() {
        GroupChangeRegisterRequestDTO body = GroupChangeRegisterRequestDTO.add(7L, "exp-np-001", List.of("teamx"));
        when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.just(Map.of("status", "accepted", "job_id", 3620)));

        assertThat(service.registerGroupChange(CLUSTER_ID, body)).isEqualTo(3620L);

        verify(postUriSpec).uri("/operations/group");
        JsonNode json = objectMapper.valueToTree(body);
        assertThat(json.get("request_id").asLong()).isEqualTo(7L);
        assertThat(json.get("op").asText()).isEqualTo("add");
        assertThat(json.get("groups").get(0).asText()).isEqualTo("teamx");
        // 다른 op 의 값은 싣지 않는다.
        assertThat(json.has("name")).isFalse();
        assertThat(json.has("members")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
            "400,INVALID_GROUP_MEMBER,INVALID_GROUP_MEMBER",
            "404,USER_NOT_FOUND,INVALID_GROUP_MEMBER",
            "400,GROUP_NAME_CONFLICTS_USER,GROUP_NAME_CONFLICTS_USER",
            "409,GROUP_NAME_RESERVED,RESERVED_GROUP_NAME",
            "404,GROUP_NOT_FOUND,GROUP_NOT_FOUND",
            "409,PRIMARY_GROUP,PRIMARY_GROUP_REMOVAL",
            "409,JOB_ALREADY_REGISTERED,GROUP_OPERATION_IN_PROGRESS",
            "400,SOMETHING_ELSE,INFRA_REQUEST_REJECTED",
            "503,JOB_STORE_UNAVAILABLE,GROUP_CHANGE_FAILED",
    })
    @DisplayName("그룹 작업 등록 거절은 본문의 error 코드로 갈라 알린다 — 문구가 바뀌어도 판정이 유지된다")
    void mapsGroupRegistrationRejections(int status, String infraCode, ErrorCode expected) {
        String body = "{\"error\": \"" + infraCode + "\", \"detail\": \"문구는 바뀔 수 있다\"}";

        assertThat(ConfigServerJobClient.groupRegistrationError(HttpStatusCode.valueOf(status), body).getErrorCode())
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("본문이 비어도 터지지 않는다 — 502 응답에 본문이 없는 경우가 있다")
    void emptyGroupRegistrationBodyIsHandled() {
        assertThat(ConfigServerJobClient.groupRegistrationError(HttpStatusCode.valueOf(502), null).getErrorCode())
                .isEqualTo(ErrorCode.GROUP_CHANGE_FAILED);
    }

    @Test
    @DisplayName("409 CLUSTER_ID_MISMATCH는 중복 작업이 아니라 Config Server 연결 구성 오류로 알린다")
    void clusterMismatchConflictIsAuthenticationFailure() {
        String body = "{\"error\":\"CLUSTER_ID_MISMATCH\",\"detail\":\"expected LAB\"}";

        assertThat(ConfigServerJobClient.registrationError(
                HttpStatusCode.valueOf(409), body, ErrorCode.POD_CREATION_FAILED).getErrorCode())
                .isEqualTo(ErrorCode.INTERNAL_CLUSTER_AUTHENTICATION_FAILED);
        assertThat(ConfigServerJobClient.groupRegistrationError(
                HttpStatusCode.valueOf(409), body).getErrorCode())
                .isEqualTo(ErrorCode.INTERNAL_CLUSTER_AUTHENTICATION_FAILED);
    }

    @Test
    @DisplayName("일반 409는 기존처럼 같은 번호 작업 진행 중으로 처리한다")
    void ordinaryConflictRemainsInvalidRequestStatus() {
        assertThat(ConfigServerJobClient.registrationError(
                HttpStatusCode.valueOf(409), "{\"error\":\"JOB_ALREADY_REGISTERED\"}",
                ErrorCode.POD_CREATION_FAILED).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST_STATUS);
    }

    @Test
    @DisplayName("비밀번호 교체 결과는 재설정 신청 번호로 조회한다")
    void getsPasswordChangeResult() {
        JobResultResponseDTO expected = new JobResultResponseDTO("12", "password", 3618L, "SUCCESS", null, null, null);
        when(responseSpec.bodyToMono(JobResultResponseDTO.class)).thenReturn(Mono.just(expected));

        assertThat(service.getResult(CLUSTER_ID, JobResults.KIND_PASSWORD, 12L)).isEqualTo(expected);
        verify(getUriSpec).uri("/operations/password/12");
    }

    @Test
    @DisplayName("작업 결과는 종류와 신청 번호로 조회한다")
    void getsResult() {
        JobResultResponseDTO expected = new JobResultResponseDTO(
                "41", "provision", 7L, "SUCCESS", null, null,
                new JobResultResponseDTO.Result(50001L, 50001L, "ailab-exp-np-001-abcd", "farm2", List.of()));
        when(responseSpec.bodyToMono(JobResultResponseDTO.class)).thenReturn(Mono.just(expected));

        JobResultResponseDTO actual = service.getResult(CLUSTER_ID, JobResults.KIND_PROVISION, 41L);

        verify(getUriSpec).uri("/operations/provision/41");
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    @DisplayName("작업 결과 조회가 빈 응답이면 외부 API 오류로 실패시킨다")
    void failsOnEmptyResult() {
        when(responseSpec.bodyToMono(JobResultResponseDTO.class)).thenReturn(Mono.empty());

        assertThatThrownBy(() -> service.getResult(CLUSTER_ID, JobResults.KIND_PROVISION, 41L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.EXTERNAL_API_ERROR);
    }

    @Test
    @DisplayName("설정되지 않은 클러스터는 다른 클라이언트로 대체하거나 결과 불명으로 감싸지 않는다")
    void unknownClusterFailsBeforeSending() {
        when(clients.configWebClient("UNKNOWN"))
                .thenThrow(new IllegalArgumentException("설정되지 않은 clusterId입니다: UNKNOWN"));

        assertThatThrownBy(() -> service.registerProvision(
                "UNKNOWN", ProvisionRegisterRequestDTO.podOnly(41L, "exp-np-001")))
                .isInstanceOf(IllegalArgumentException.class)
                .isNotInstanceOf(JobRegistrationUnconfirmedException.class)
                .hasMessageContaining("UNKNOWN");

        verify(configWebClient, never()).post();
    }

    @Test
    @DisplayName("작업 단계 기록 조회가 빈 응답이면 외부 API 오류로 실패시킨다")
    void failsOnEmptySteps() {
        when(responseSpec.bodyToMono(JobStepsResponseDTO.class)).thenReturn(Mono.empty());

        assertThatThrownBy(() -> service.getSteps(CLUSTER_ID, JobResults.KIND_PROVISION, 41L))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ErrorCode.EXTERNAL_API_ERROR);
    }

    @Test
    @DisplayName("작업 결과 조회는 config-server가 응답하지 않으면 공용 응답 제한보다 짧게 끊고 외부 API 오류로 실패시킨다")
    void resultReadTimesOut() throws Exception {
        VirtualTimeScheduler clock = VirtualTimeScheduler.getOrSet();
        try {
            when(responseSpec.bodyToMono(JobResultResponseDTO.class)).thenReturn(Mono.never());

            CompletableFuture<Throwable> call = CompletableFuture.supplyAsync(() -> {
                try {
                    service.getResult(CLUSTER_ID, JobResults.KIND_PROVISION, 41L);
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });
            // 구독이 걸린 뒤에 시간을 돌려야 timeout 예약이 가상 시계에 올라간다.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!call.isDone() && clock.getScheduledTaskCount() == 0 && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            clock.advanceTimeBy(ConfigServerJobClient.READ_TIMEOUT);

            assertThat(call.get(5, TimeUnit.SECONDS))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.EXTERNAL_API_ERROR);
        } finally {
            VirtualTimeScheduler.reset();
        }
    }

    @Nested
    @DisplayName("registerRevoke")
    class RegisterRevoke {

        private final RevokeRegisterRequestDTO podRevoke =
                new RevokeRegisterRequestDTO(41L, "ailab-exp-np-001-abcd", null, null, false);

        @Test
        @DisplayName("같은 신청의 회수 작업이 이미 진행 중이면(409) INVALID_REQUEST_STATUS로 알린다")
        void conflictIsInvalidRequestStatus() {
            when(responseSpec.bodyToMono(Map.class))
                    .thenReturn(Mono.error(new BusinessException("이미 처리 중", ErrorCode.INVALID_REQUEST_STATUS)));

            assertThatThrownBy(() -> service.registerRevoke(CLUSTER_ID, podRevoke, ErrorCode.POD_DELETION_FAILED))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_REQUEST_STATUS);
        }

        @Test
        @DisplayName("예기치 않은 등록 오류는 호출자가 준 오류 코드로 올린다")
        void unexpectedErrorUsesCallerCode() {
            when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.error(new RuntimeException("connection reset")));

            assertThatThrownBy(() -> service.registerRevoke(
                    CLUSTER_ID, podRevoke, ErrorCode.UBUNTU_USER_DELETION_FAILED))
                    .isInstanceOf(BusinessException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.UBUNTU_USER_DELETION_FAILED);
        }
    }

    @Nested
    @DisplayName("등록 실패의 원인 보존")
    class RegistrationFailureCause {

        @Test
        @DisplayName("등록 중 예기치 않은 오류는 원인을 잃지 않고 올린다 — 호출자가 연결 실패를 가려낸다")
        void registerKeepsCause() {
            when(responseSpec.bodyToMono(Map.class)).thenReturn(
                    Mono.error(new RuntimeException(new java.net.ConnectException("refused"))));

            assertThatThrownBy(() -> service.registerRevoke(CLUSTER_ID,
                    new RevokeRegisterRequestDTO(41L, "pod", null, null, false), ErrorCode.POD_DELETION_FAILED))
                    .isInstanceOf(BusinessException.class)
                    .isNotInstanceOf(JobRegistrationUnconfirmedException.class)
                    .satisfies(e -> assertThat(JobResults.neverReachedServer(e)).isTrue());
        }

        @Test
        @DisplayName("요청이 닿았을 수 있는데 답을 받지 못하면 결과 불명으로 올린다 — 작업이 등록돼 있을 수 있다")
        void lostResponseIsUnconfirmed() {
            when(responseSpec.bodyToMono(Map.class)).thenReturn(Mono.error(new RuntimeException("connection reset")));

            assertThatThrownBy(() -> service.registerPasswordChange(CLUSTER_ID,
                    new PasswordChangeRegisterRequestDTO(12L, "honggildong", "$6$new$hash")))
                    .isInstanceOf(JobRegistrationUnconfirmedException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.UBUNTU_PASSWORD_CHANGE_FAILED);
        }

        @Test
        @DisplayName("실행기가 답으로 거절한 등록은 결과 불명이 아니다")
        void rejectionIsNotUnconfirmed() {
            when(responseSpec.bodyToMono(Map.class))
                    .thenReturn(Mono.error(new BusinessException("이미 처리 중", ErrorCode.INVALID_REQUEST_STATUS)));

            assertThatThrownBy(() -> service.registerPasswordChange(CLUSTER_ID,
                    new PasswordChangeRegisterRequestDTO(12L, "honggildong", "$6$new$hash")))
                    .isNotInstanceOf(JobRegistrationUnconfirmedException.class)
                    .hasFieldOrPropertyWithValue("errorCode", ErrorCode.INVALID_REQUEST_STATUS);
        }
    }

    /**
     * config-server와 주고받는 본문은 필드 이름이 계약이다. 이름이 어긋나면 등록은 400으로 떨어지고
     * 결과는 조용히 null이 되므로, 직렬화 결과를 직접 확인한다.
     */
    @Nested
    @DisplayName("config-server와의 본문 계약")
    class BodyContract {

        @Test
        @DisplayName("계정 생성이 필요한 등록 본문")
        void provisionWithAccount() throws Exception {
            UserCreationRequestDTO creation = new UserCreationRequestDTO(
                    41L, "exp-np-001", "$6$salt$hash", "홍길동", "exp-np-001", false,
                    List.of(new UserCreationRequestDTO.SupplementaryGroup("ASCP", 20004L)), null);

            JsonNode json = objectMapper.readTree(
                    objectMapper.writeValueAsString(ProvisionRegisterRequestDTO.withAccount(creation)));

            assertThat(json.get("request_id").asLong()).isEqualTo(41L);
            assertThat(json.get("username").asText()).isEqualTo("exp-np-001");
            JsonNode account = json.get("account");
            assertThat(account.get("passwd_hash").asText()).isEqualTo("$6$salt$hash");
            assertThat(account.has("passwd_base64")).isFalse();
            assertThat(account.get("gecos").asText()).isEqualTo("홍길동");
            assertThat(account.get("primary_group_name").asText()).isEqualTo("exp-np-001");
            assertThat(account.get("supplementary_groups").get(0).get("name").asText()).isEqualTo("ASCP");
            assertThat(account.get("supplementary_groups").get(0).get("gid").asLong()).isEqualTo(20004L);
        }

        @Test
        @DisplayName("예전 UID가 있으면 expected_uid로 보내고, 없으면 필드를 빼서 새 계정만 허용한다")
        void provisionExpectedUid() throws Exception {
            UserCreationRequestDTO withUid = new UserCreationRequestDTO(
                    41L, "exp-np-001", "$6$salt$hash", "홍길동", "exp-np-001", false, List.of(), 55000L);
            UserCreationRequestDTO withoutUid = new UserCreationRequestDTO(
                    41L, "exp-np-001", "$6$salt$hash", "홍길동", "exp-np-001", false, List.of(), null);

            JsonNode a = objectMapper.readTree(objectMapper.writeValueAsString(ProvisionRegisterRequestDTO.withAccount(withUid)));
            JsonNode b = objectMapper.readTree(objectMapper.writeValueAsString(ProvisionRegisterRequestDTO.withAccount(withoutUid)));

            assertThat(a.get("account").get("expected_uid").asLong()).isEqualTo(55000L);
            assertThat(b.get("account").has("expected_uid")).isFalse();
        }

        @Test
        @DisplayName("계정을 재사용하는 등록 본문에는 account가 아예 없다")
        void provisionWithoutAccount() throws Exception {
            JsonNode json = objectMapper.readTree(
                    objectMapper.writeValueAsString(ProvisionRegisterRequestDTO.podOnly(41L, "exp-np-001")));

            // 키가 있는데 값이 null이면 config-server가 계정 단계를 돌리려다 400으로 떨어진다.
            assertThat(json.has("account")).isFalse();
        }

        @Test
        @DisplayName("회수 등록 본문")
        void revokeBody() throws Exception {
            JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(
                    new RevokeRegisterRequestDTO(41L, "ailab-exp-np-001-abcd", "exp-np-001", "farm2", true)));

            assertThat(json.get("request_id").asLong()).isEqualTo(41L);
            assertThat(json.get("pod_name").asText()).isEqualTo("ailab-exp-np-001-abcd");
            assertThat(json.get("node_name").asText()).isEqualTo("farm2");
            assertThat(json.get("delete_account").asBoolean()).isTrue();
        }

        @Test
        @DisplayName("작업 결과 응답을 그대로 읽는다")
        void readsResultResponse() throws Exception {
            String body = """
                    {"request_id":"41","kind":"provision","job_id":12,"phase":"SUCCESS","error_code":null,
                     "updated_at":"2026-09-13 01:02:03",
                     "result":{"uid":50001,"gid":50001,"pod_name":"ailab-exp-np-001-abcd","node":"farm2",
                               "ports":[{"internal_port":22,"external_port":32001,"usage_purpose":"ssh"}]}}
                    """;

            JobResultResponseDTO result = objectMapper.readValue(body, JobResultResponseDTO.class);

            assertThat(result.phase()).isEqualTo(JobResults.PHASE_SUCCESS);
            assertThat(result.jobId()).isEqualTo(12L);
            assertThat(result.result().uid()).isEqualTo(50001L);
            assertThat(result.result().podName()).isEqualTo("ailab-exp-np-001-abcd");
            assertThat(result.result().node()).isEqualTo("farm2");
            assertThat(result.result().ports()).hasSize(1);
            assertThat(result.result().ports().get(0).externalPort()).isEqualTo(32001);
            assertThat(result.result().ports().get(0).usagePurpose()).isEqualTo("ssh");
        }

        @Test
        @DisplayName("작업 단계 기록 응답을 그대로 읽고, 화면에 같은 이름(snake_case)으로 내보낸다")
        void readsAndWritesStepsResponse() throws Exception {
            String body = """
                    {"request_id":"3","kind":"provision","jobs":[{"job_id":432,"started_at":"2026-09-15T05:07:41Z",
                      "finished_at":"2026-09-15T05:07:50Z","phase":"SUCCESS","error_code":null,
                      "steps":[{"at":"2026-09-15T05:07:48Z","action":"PROVISION","phase":"RETRY","attempt":2,
                                "probe":null,"step":"step_verify_endpoint","error_code":"VERIFY_ENDPOINT_FAILED","summary":null},
                               {"at":"2026-09-15T05:07:50Z","action":"VERIFY_ACCESS","phase":"SUCCESS","attempt":2,
                                "probe":"endpoint","step":null,"error_code":null,"summary":{"connected":true}}]}]}
                    """;

            JobStepsResponseDTO steps = objectMapper.readValue(body, JobStepsResponseDTO.class);

            JobStepsResponseDTO.Job job = steps.jobs().get(0);
            assertThat(job.jobId()).isEqualTo(432L);
            assertThat(job.finishedAt()).isEqualTo("2026-09-15T05:07:50Z");
            assertThat(job.steps().get(0).step()).isEqualTo("step_verify_endpoint");
            assertThat(job.steps().get(1).probe()).isEqualTo("endpoint");
            assertThat(job.steps().get(1).summary()).containsEntry("connected", true);

            JsonNode out = objectMapper.readTree(objectMapper.writeValueAsString(steps));
            assertThat(out.get("jobs").get(0).get("job_id").asLong()).isEqualTo(432L);
            assertThat(out.get("jobs").get(0).get("steps").get(0).get("error_code").asText()).isEqualTo("VERIFY_ENDPOINT_FAILED");
        }

        @Test
        @DisplayName("등록 이력이 없는 신청은 phase가 none이고 결과가 비어 있다")
        void readsNonePhase() throws Exception {
            JobResultResponseDTO result = objectMapper.readValue(
                    "{\"request_id\":\"41\",\"kind\":\"provision\",\"phase\":\"none\"}", JobResultResponseDTO.class);

            assertThat(result.phase()).isEqualTo(JobResults.PHASE_NONE);
            assertThat(result.result()).isNull();
        }
    }
}
