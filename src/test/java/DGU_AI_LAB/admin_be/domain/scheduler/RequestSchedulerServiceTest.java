package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.support.Alerts;
import DGU_AI_LAB.admin_be.domain.requests.job.JobClient;
import DGU_AI_LAB.admin_be.domain.requests.job.JobResults;
import DGU_AI_LAB.admin_be.AdminBeApplication;
import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.containerImage.entity.ContainerImage;
import DGU_AI_LAB.admin_be.domain.containerImage.repository.ContainerImageRepository;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.requests.dto.response.JobResultResponseDTO;
import DGU_AI_LAB.admin_be.domain.requests.service.UbuntuAccountService;
import DGU_AI_LAB.admin_be.domain.resourceGroups.entity.ResourceGroup;
import DGU_AI_LAB.admin_be.domain.resourceGroups.repository.ResourceGroupRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.global.util.MessageUtils;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = AdminBeApplication.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
public class RequestSchedulerServiceTest {

    @Autowired
    private RequestSchedulerService requestSchedulerService;

    @Autowired
    private RevokeJobPoller revokeJobPoller;

    @Autowired
    private MessageUtils messageUtils;

    // --- Mocks ---
    @MockitoBean
    private AlarmService alarmService;

    @MockitoBean
    private UbuntuAccountService ubuntuAccountService;

    @MockitoBean
    private JobClient jobClient;

    @Autowired private RequestRepository requestRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ResourceGroupRepository resourceGroupRepository;
    @Autowired private ContainerImageRepository containerImageRepository;

    @PersistenceContext
    private EntityManager em;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final LocalDateTime MOCK_NOW = LocalDateTime.of(2025, 11, 10, 10, 30, 0);

    @BeforeEach
    void cleanUpTestData() {
        deleteTestUser();
    }

    @AfterEach
    void tearDown() {
        deleteTestUser();
    }

    private void deleteTestUser() {
        userRepository.findByEmail("test@dgu.ac.kr").ifPresent(user -> {
            requestRepository.deleteAllInBatch(requestRepository.findAllByUser_UserId(user.getUserId()));
            userRepository.deleteById(user.getUserId());
        });
    }

    @Test
    @DisplayName("스케줄러 통합 테스트: 만료 삭제(이벤트) 및 1/3/7일 전 알림 발송 검증")
    void runScheduler_IntegrationTest() {

        // 1. 기초 데이터 세팅
        User testUser = userRepository.save(User.builder()
                .email("test@dgu.ac.kr")
                .ubuntuUsername("testuser")
                .name("테스트유저")
                .password("encoded_pw")
                .studentId("2020111111")
                .phone("010-1234-5678")
                .department("AI융합학부")
                .build());

        ResourceGroup testRg = resourceGroupRepository.save(ResourceGroup.builder()
                .serverName("FARM")
                .resourceGroupName("RTX 3090")
                .build());

        ContainerImage testImage = containerImageRepository.save(ContainerImage.builder()
                .imageName("cuda")
                .imageVersion("11.8")
                .cudaVersion("11.8")
                .description("Test Image")
                .build());

        // 2. Request 생성
        // (1) 만료 (어제)
        Request reqExpired = createTestRequest(MOCK_NOW.minusDays(1), Status.FULFILLED, testUser, testRg, testImage);
        // (2) 1일 전 (내일)
        Request req1Day = createTestRequest(MOCK_NOW.plusDays(1).withHour(12), Status.FULFILLED, testUser, testRg, testImage);
        // (3) 3일 전
        Request req3Day = createTestRequest(MOCK_NOW.plusDays(3).withHour(14), Status.FULFILLED, testUser, testRg, testImage);
        // (4) 7일 전
        Request req7Day = createTestRequest(MOCK_NOW.plusDays(7).withHour(15), Status.FULFILLED, testUser, testRg, testImage);
        // (5) 넉넉함
        createTestRequest(MOCK_NOW.plusDays(30), Status.FULFILLED, testUser, testRg, testImage);


        // --- Given: 시간 고정 & 스케줄러 실행 ---
        try (MockedStatic<LocalDateTime> mockedTime = Mockito.mockStatic(LocalDateTime.class, Mockito.CALLS_REAL_METHODS)) {
            mockedTime.when(LocalDateTime::now).thenReturn(MOCK_NOW);
            mockedTime.when(() -> LocalDateTime.now(any(ZoneId.class))).thenReturn(MOCK_NOW);

            when(jobClient.registerRevoke(any(String.class), any(), any())).thenReturn(555L);
            requestSchedulerService.runScheduler();

            // 만료 스케줄러는 회수 작업만 등록하고 돌아온다 — 결과는 회수 결과 폴러가 반영한다.
            assertThat(requestRepository.findById(reqExpired.getRequestId()).orElseThrow().getStatus())
                    .isEqualTo(Status.EXPIRING);
            when(jobClient.getResult("FARM", JobResults.KIND_REVOKE, reqExpired.getRequestId())).thenReturn(
                    new JobResultResponseDTO(null, JobResults.KIND_REVOKE, 555L, JobResults.PHASE_SUCCESS, null, null, null));
            revokeJobPoller.pollRevokeJobs();
        }

        // --- Then: 검증 ---

        // 1. [삭제 검증] reqExpired
        Request deletedResult = requestRepository.findById(reqExpired.getRequestId()).orElseThrow();
        assertThat(deletedResult.getStatus()).isEqualTo(Status.DELETED);
        // 만료는 Pod만 지운다 — 우분투 계정은 웹 계정 소유라 사용자 삭제/비활성화에서만 회수된다.
        verify(ubuntuAccountService, never()).registerAccountRevoke(anyString(), anyString(), any(), any());

        // [이벤트 리스너 검증] -> 삭제 완료 알림 (MessageUtils 사용 검증)
        // subject: notification.expired.detail.subject
        // body: notification.expired.detail.body ({0}이름, {1}서버, {2}계정, {3}컨테이너, {4}포트, {5}만료일, {6}홈 안내)
        // 테스트 요청은 podName 미설정(null), 포트 없음("없음"). 30일 남은 컨테이너가 있어 홈은 유지된다고 알린다.
        String expectedDelSubject = messageUtils.get("notification.expired.detail.subject");
        String expectedDelBody = messageUtils.get("notification.expired.detail.body",
                testUser.getName(), "FARM", "testuser",
                reqExpired.getPodName(),
                "없음",
                reqExpired.getExpiresAt().toLocalDate().toString(),
                messageUtils.get("notification.home.kept", "testuser", "FARM"));

        verify(alarmService).notifyUser(
                eq(testUser.getName()),
                eq(testUser.getEmail()),
                eq(expectedDelSubject),
                eq(expectedDelBody)
        );

        // 처리 기록 검증: 삭제 1회
        // notification.admin.delete.success ({0}서버 표시, {1}계정, {2}서버)
        assertThat(Alerts.recorded(alarmService))
                .containsExactly("notification.admin.delete.success FARM testuser FARM");


        // 2. [알림 검증] 1일 전 (req1Day)
        verifyPreExpiryAlert(req1Day, "1일", testUser);

        // 3. [알림 검증] 3일 전 (req3Day)
        verifyPreExpiryAlert(req3Day, "3일", testUser);

        // 4. [알림 검증] 7일 전 (req7Day)
        verifyPreExpiryAlert(req7Day, "7일", testUser);


        // 5. [총 호출 횟수 검증]
        // 사용자 알림: 삭제1 + 1일전1 + 3일전1 + 7일전1 = 4회
        verify(alarmService, times(4)).notifyUser(anyString(), anyString(), anyString(), anyString());
        assertThat(Alerts.needsAction(alarmService)).isEmpty();
    }

    @Test
    @DisplayName("정지된 PROCESSING 요청은 PENDING으로 복구되고, MIGRATING 요청은 자동 복구 없이 알림만 발송된다")
    void reconcileStaleInFlightRequests_recoversProcessingAndAlertsMigratingOnly() {
        User testUser = userRepository.save(User.builder()
                .email("test@dgu.ac.kr")
                .ubuntuUsername("testuser")
                .name("테스트유저")
                .password("encoded_pw")
                .studentId("2020111111")
                .phone("010-1234-5678")
                .department("AI융합학부")
                .build());

        ResourceGroup testRg = resourceGroupRepository.save(ResourceGroup.builder()
                .serverName("FARM")
                .resourceGroupName("RTX 3090")
                .build());

        ContainerImage testImage = containerImageRepository.save(ContainerImage.builder()
                .imageName("cuda")
                .imageVersion("11.8")
                .cudaVersion("11.8")
                .description("Test Image")
                .build());

        // (1) 10분 넘게 방치된 PROCESSING — PENDING으로 복구돼야 한다
        Request staleProcessing = createTestRequest(MOCK_NOW.plusDays(30), Status.PENDING, testUser, testRg, testImage);
        staleProcessing.markAsProcessing();
        requestRepository.saveAndFlush(staleProcessing);

        // (2) 40분 넘게 방치된 MIGRATING — 인프라 충돌 위험 때문에 자동 복구 없이 알림만
        Request staleMigrating = createTestRequest(MOCK_NOW.plusDays(30), Status.FULFILLED, testUser, testRg, testImage);
        staleMigrating.beginMigration();
        requestRepository.saveAndFlush(staleMigrating);

        // (3) 30분째 MIGRATING — 재시작은 변경분 굽기에 30분까지 걸리므로 MIGRATING 임계(40분) 안이다. 알리지 않는다.
        Request slowMigrating = createTestRequest(MOCK_NOW.plusDays(30), Status.FULFILLED, testUser, testRg, testImage);
        slowMigrating.beginMigration();
        requestRepository.saveAndFlush(slowMigrating);

        // (4) 방금 PROCESSING이 된 요청(임계치 이내) — 정상 처리 중이므로 건드리면 안 된다
        Request freshProcessing = createTestRequest(MOCK_NOW.plusDays(30), Status.PENDING, testUser, testRg, testImage);
        freshProcessing.markAsProcessing();
        requestRepository.saveAndFlush(freshProcessing);

        // updatedAt은 @LastModifiedDate라 일반 save로는 과거로 되돌릴 수 없다 — 벌크 JPQL
        // UPDATE로 감사(auditing) 리스너를 우회해 (1),(2)만 임계치 밖으로 되돌린다. 이 테스트
        // 클래스엔 @Transactional이 없어 벌크 update/delete 쿼리는 명시적 트랜잭션이 필요하다.
        new TransactionTemplate(transactionManager).execute(status -> {
            em.createQuery("UPDATE Request r SET r.updatedAt = :ts WHERE r.requestId IN :ids")
                    .setParameter("ts", MOCK_NOW.minusMinutes(30))
                    .setParameter("ids", List.of(staleProcessing.getRequestId(), slowMigrating.getRequestId()))
                    .executeUpdate();
            em.createQuery("UPDATE Request r SET r.updatedAt = :ts WHERE r.requestId = :id")
                    .setParameter("ts", MOCK_NOW.minusMinutes(50))
                    .setParameter("id", staleMigrating.getRequestId())
                    .executeUpdate();
            return null;
        });
        em.clear();

        // 생성 작업이 등록되지 않은 채 멈춘 신청 — 되돌림 대상이다.
        when(jobClient.getResult(any(String.class), anyString(), anyLong())).thenReturn(
                new JobResultResponseDTO(null, JobResults.KIND_PROVISION, null, JobResults.PHASE_NONE, null, null, null));

        try (MockedStatic<LocalDateTime> mockedTime = Mockito.mockStatic(LocalDateTime.class, Mockito.CALLS_REAL_METHODS)) {
            mockedTime.when(LocalDateTime::now).thenReturn(MOCK_NOW);
            mockedTime.when(() -> LocalDateTime.now(any(ZoneId.class))).thenReturn(MOCK_NOW);

            requestSchedulerService.reconcileStaleInFlightRequests();
        }

        assertThat(requestRepository.findById(staleProcessing.getRequestId()).orElseThrow().getStatus())
                .isEqualTo(Status.PENDING);
        assertThat(requestRepository.findById(staleMigrating.getRequestId()).orElseThrow().getStatus())
                .isEqualTo(Status.MIGRATING);
        assertThat(requestRepository.findById(slowMigrating.getRequestId()).orElseThrow().getStatus())
                .isEqualTo(Status.MIGRATING);
        assertThat(requestRepository.findById(freshProcessing.getRequestId()).orElseThrow().getStatus())
                .isEqualTo(Status.PROCESSING);

        assertThat(Alerts.needsAction(alarmService)).containsExactlyInAnyOrder(
                "notification.admin.request.stale-processing " + staleProcessing.getRequestId() + " testuser 20",
                "notification.admin.request.stale-migrating " + staleMigrating.getRequestId() + " testuser 40");
    }

    // [헬퍼] 만료 예고 알림 검증 로직 분리
    private void verifyPreExpiryAlert(Request request, String dayLabel, User user) {
        // subject: notification.pre-expiry.subject ({0} 기간)
        String expectedSubject = messageUtils.get("notification.pre-expiry.subject", dayLabel);

        // body: notification.pre-expiry.body ({0}이름, {1}기간, {2}날짜, {3}서버, {4}계정, {5}홈 안내)
        // 더 오래 남는 컨테이너(30일)가 있어 홈은 유지된다고 알린다.
        String expectedBody = messageUtils.get("notification.pre-expiry.body",
                user.getName(),
                dayLabel,
                request.getExpiresAt().toLocalDate().toString(),
                request.getResourceGroup().getServerName(),
                request.getUbuntuUsername(),
                messageUtils.get("notification.home.kept", request.getUbuntuUsername(), request.getServerName())
        );

        verify(alarmService).notifyUser(
                eq(user.getName()),
                eq(user.getEmail()),
                eq(expectedSubject),
                eq(expectedBody)
        );
    }

    private Request createTestRequest(LocalDateTime expiresAt, Status status,
                                      User testUser, ResourceGroup testRg, ContainerImage testImage) {
        Request req = Request.builder()
                .expiresAt(expiresAt)
                .usagePurpose("test")
                .formAnswers("{}")
                .user(testUser)
                .resourceGroup(testRg)
                .containerImage(testImage)
                .build();

        if (status == Status.FULFILLED || status == Status.DELETED) {
            req.markAsProcessing();
            req.prepareAsyncApproval(testImage, testRg, "approved");
            req.completeApproval();
        }

        if (status == Status.DELETED) {
            req.beginExpiry();
            req.deleteAfterCleanup();
        }

        return requestRepository.saveAndFlush(req);
    }
}
