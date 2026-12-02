package DGU_AI_LAB.admin_be.domain.requests.controller;

import DGU_AI_LAB.admin_be.domain.requests.dto.request.ApprovalRequestDTO;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import DGU_AI_LAB.admin_be.domain.requests.job.JobHistoryService;
import DGU_AI_LAB.admin_be.domain.requests.service.AdminRequestCommandService;
import DGU_AI_LAB.admin_be.domain.requests.service.AdminRequestQueryService;
import DGU_AI_LAB.admin_be.support.WebMvcTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import DGU_AI_LAB.admin_be.domain.requests.service.PodMigrationService;
import DGU_AI_LAB.admin_be.domain.requests.service.RequestExpiryService;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.ProvisioningStatusResponseDTO;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@WebMvcTest(
        value = AdminRequestController.class,
        excludeAutoConfiguration = {SecurityAutoConfiguration.class}
)
class AdminRequestControllerTest extends WebMvcTestSupport {

    @Autowired
    private MockMvc mockMvc;

    @Autowired private AdminRequestController adminRequestController;
    @MockitoBean private AdminRequestCommandService adminRequestCommandService;
    @MockitoBean private AdminRequestQueryService adminRequestQueryService;
    @MockitoBean private PodMigrationService podMigrationService;
    @MockitoBean private JobHistoryService jobHistoryService;
    @MockitoBean private RequestExpiryService requestExpiryService;

    @Test
    @DisplayName("GET /: 조건 없이 부르면 모든 상태·전체 기간으로 조회한다")
    void listWithoutFilters() throws Exception {
        mockMvc.perform(get("/api/admin/requests"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        verify(adminRequestQueryService).getRequests(null, null);
    }

    @Test
    @DisplayName("GET /: 상태와 시작 시각을 조회 조건으로 넘긴다")
    void listWithFilters() throws Exception {
        mockMvc.perform(get("/api/admin/requests")
                        .param("status", "PENDING", "PROCESSING")
                        .param("createdFrom", "2026-07-13T00:00:00"))
                .andExpect(status().isOk());

        verify(adminRequestQueryService).getRequests(
                List.of(Status.PENDING, Status.PROCESSING), LocalDateTime.of(2026, 7, 13, 0, 0));
    }

    @Test
    @DisplayName("GET /: 없는 상태 이름이면 400이고 조회하지 않는다")
    void listRejectsUnknownStatus() throws Exception {
        mockMvc.perform(get("/api/admin/requests").param("status", "NOPE"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(adminRequestQueryService);
    }

    @Test
    @DisplayName("GET /status-counts: 상태별 건수를 반환한다")
    void statusCounts() throws Exception {
        when(adminRequestQueryService.getRequestStatusCounts(null)).thenReturn(Map.of(Status.PENDING, 2L));

        mockMvc.perform(get("/api/admin/requests/status-counts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.PENDING").value(2));
    }

    @Test
    @DisplayName("GET /{id}/provisioning-status: 실행기가 준 진행 단계를 그대로 전한다")
    void provisioningStatus() throws Exception {
        when(jobHistoryService.getProvisioningStatus(12L))
                .thenReturn(new ProvisioningStatusResponseDTO("pulling_image", "이미지 다운로드 중"));

        mockMvc.perform(get("/api/admin/requests/12/provisioning-status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stage").value("pulling_image"))
                .andExpect(jsonPath("$.data.message").value("이미지 다운로드 중"));
    }

    @Test
    @DisplayName("GET /{id}: 경로의 신청 번호로 한 건을 조회한다")
    void getOne() throws Exception {
        mockMvc.perform(get("/api/admin/requests/12"))
                .andExpect(status().isOk());

        verify(adminRequestQueryService).getRequest(12L);
    }

    private static final String APPROVAL_BODY =
            "{\"imageId\": 3, \"resourceGroupId\": 2, \"adminComment\": \"ok\", \"professorApprovalConfirmed\": true}";

    private MockMvc approvalMvc() {
        return MockMvcBuilders.standaloneSetup(adminRequestController)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @Test
    @DisplayName("POST /{id}/approval: 경로의 신청 번호로 생성 작업을 등록하고 승인한 관리자를 기록해 202를 반환한다")
    void approvalIsAccepted() throws Exception {
        User admin = User.builder().email("a@dgu.ac.kr").password("p").name("관리자")
                .studentId("1").phone("010").department("과").build();
        ReflectionTestUtils.setField(admin, "userId", 77L);
        CustomUserDetails principal = new CustomUserDetails(admin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        try {
            approvalMvc().perform(post("/api/admin/requests/12/approval")
                            .contentType(MediaType.APPLICATION_JSON).content(APPROVAL_BODY))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.status").value(202));
        } finally {
            SecurityContextHolder.clearContext();
        }

        verify(adminRequestCommandService).approveRequest(argThat(dto ->
                dto.requestId() == 12L && dto.imageId() == 3L && dto.resourceGroupId() == 2
                        && Long.valueOf(77L).equals(dto.professorApprovedByAdminId())));
    }

    @Test
    void adminApprovalForwardsVerifiedExistingHome() throws Exception {
        User admin = User.builder().email("a@dgu.ac.kr").password("p").name("관리자")
                .studentId("1").phone("010").department("과").build();
        ReflectionTestUtils.setField(admin, "userId", 77L);
        CustomUserDetails principal = new CustomUserDetails(admin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        try {
            approvalMvc().perform(post("/api/admin/requests/12/approval/existing-home").contentType(MediaType.APPLICATION_JSON).content("""
                    {"imageId":3,"resourceGroupId":2,"professorApprovalConfirmed":true,
                     "existingHome":{"expectedUid":20006,"expectedGid":20005,"primaryGroupName":"labmiggroup"}}
                    """)).andExpect(status().isAccepted());
        } finally {
            SecurityContextHolder.clearContext();
        }
        verify(adminRequestCommandService).approveRequest(argThat(dto ->
                Long.valueOf(77L).equals(dto.professorApprovedByAdminId()) && dto.existingHome().expectedUid() == 20006L
                        && dto.existingHome().expectedGid() == 20005L && dto.existingHome().primaryGroupName().equals("labmiggroup")));
    }

    @Test
    void existingHomeAndOrdinaryApprovalAreNotInterchangeable() {
        var ids = new ApprovalRequestDTO.ExistingHome(20006L, 20005L, "labmiggroup");
        assertThatThrownBy(() -> adminRequestController.approveRequest(12L, 77L,
                new ApprovalRequestDTO(3L, 2, null, true, ids))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> adminRequestController.approveExistingHome(12L, 77L,
                new ApprovalRequestDTO(3L, 2, null, true))).isInstanceOf(BusinessException.class);
        verifyNoInteractions(adminRequestCommandService);
    }

    @Test
    @DisplayName("POST /{id}/approval: 로그인한 관리자를 알 수 없으면 승인하지 않는다")
    void approvalWithoutPrincipalIsRejected() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(post("/api/admin/requests/12/approval")
                        .contentType(MediaType.APPLICATION_JSON).content(APPROVAL_BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(adminRequestCommandService);
    }

    @Test
    @DisplayName("POST /{id}/approval: 지도교수 승인 확인이 없거나 false면 400이고 승인하지 않는다")
    void approvalRequiresProfessorConfirmation() throws Exception {
        for (String body : new String[]{
                "{\"imageId\": 3, \"resourceGroupId\": 2}",
                "{\"imageId\": 3, \"resourceGroupId\": 2, \"professorApprovalConfirmed\": false}"}) {
            mockMvc.perform(post("/api/admin/requests/12/approval")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(adminRequestCommandService);
    }

    @Test
    @DisplayName("POST /{id}/approval: 이미지가 없으면 400이고 승인하지 않는다")
    void approvalValidatesBody() throws Exception {
        mockMvc.perform(post("/api/admin/requests/12/approval")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resourceGroupId\": 2}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(adminRequestCommandService);
    }

    @Test
    @DisplayName("POST /{id}/rejection: 경로의 신청 번호로 거절하고 200을 반환한다")
    void rejection() throws Exception {
        mockMvc.perform(post("/api/admin/requests/13/rejection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminComment\": \"사유\"}"))
                .andExpect(status().isOk());
        verify(adminRequestCommandService).rejectRequest(argThat(dto -> dto.requestId() == 13L && "사유".equals(dto.adminComment())));
    }

    @Test
    @DisplayName("POST /{id}/migrations: 마이그레이션 작업을 등록하고 202를 반환한다")
    void migrationIsAccepted() throws Exception {
        mockMvc.perform(post("/api/admin/requests/14/migrations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodes\": [\"farm2\", \"farm7\"], \"force\": true}"))
                .andExpect(status().isAccepted());
        verify(podMigrationService).startMigration(eq(14L), argThat(dto -> Boolean.TRUE.equals(dto.force()) && dto.nodes().size() == 2));
    }

    @Test
    @DisplayName("DELETE /{id}/container: 그 신청의 컨테이너만 회수한다 — 사용자 단위 정리 경로를 타지 않는다")
    void containerDeleteIsScopedToOneRequest() throws Exception {
        mockMvc.perform(delete("/api/admin/requests/15/container"))
                .andExpect(status().isAccepted());

        // 경로의 신청 번호 하나로만 회수한다. 예전에는 화면의 이 버튼이 계정 회수 API를 불러
        // 그 사용자의 컨테이너가 전부 사라졌다 — 그 회귀를 여기서 막는다.
        verify(requestExpiryService).deleteContainerByAdmin(15L);
        verifyNoInteractions(adminRequestCommandService);
    }

    @Test
    @DisplayName("POST /{id}/container/force-complete: 경로의 신청 번호를 강제 완료 처리하고 200을 반환한다")
    void forceCompleteRevoke() throws Exception {
        mockMvc.perform(post("/api/admin/requests/16/container/force-complete"))
                .andExpect(status().isOk());

        verify(requestExpiryService).forceCompleteRevoke(16L);
        verifyNoInteractions(adminRequestCommandService);
    }
}
