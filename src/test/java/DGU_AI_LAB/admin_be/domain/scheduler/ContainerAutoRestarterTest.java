package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO;
import DGU_AI_LAB.admin_be.domain.pod.dto.response.StoppedPodDTO.EvictionCause;
import DGU_AI_LAB.admin_be.domain.requests.dto.request.RestartPodRequestDTO;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.service.ContainerAutoRestartLedger;
import DGU_AI_LAB.admin_be.domain.requests.service.PodMigrationService;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.global.util.MessageUtils;
import DGU_AI_LAB.admin_be.support.Alerts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ContainerAutoRestarter")
class ContainerAutoRestarterTest {

    private static final Instant NOW = Instant.parse("2026-12-16T03:00:00Z");
    private static final String RECENT = "2026-12-16T02:50:00Z";

    @Mock private PodMigrationService podMigrationService;
    @Mock private AlarmService alarmService;

    private ContainerAutoRestartLedger ledger;
    private ContainerAutoRestarter restarter;
    private Request request;

    @BeforeEach
    void setUp() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        ledger = new ContainerAutoRestartLedger();
        restarter = new ContainerAutoRestarter(podMigrationService, ledger, alarmService, new MessageUtils(source),
                Clock.fixed(NOW, ZoneOffset.UTC));

        User user = mock(User.class);
        when(user.getName()).thenReturn("홍길동");
        when(user.getEmail()).thenReturn("a@example.com");
        request = mock(Request.class);
        when(request.getRequestId()).thenReturn(28L);
        when(request.getUbuntuUsername()).thenReturn("duong");
        when(request.getServerName()).thenReturn("LAB");
        when(request.getNodeName()).thenReturn("lab5");
        when(request.getUser()).thenReturn(user);
    }

    private static StoppedPodDTO pod(String reason, EvictionCause cause, String finishedAt) {
        return new StoppedPodDTO("ailab-duong-1", "lab5", reason, cause == null ? 137 : null, finishedAt, cause);
    }

    private RestartPodRequestDTO startedWith() {
        ArgumentCaptor<RestartPodRequestDTO> dto = ArgumentCaptor.forClass(RestartPodRequestDTO.class);
        verify(podMigrationService).startRestart(eq(28L), dto.capture());
        return dto.getValue();
    }

    private String userBody() {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(alarmService).notifyUser(eq("홍길동"), eq("a@example.com"), anyString(), body.capture());
        return body.getValue();
    }

    @Test
    @DisplayName("메모리 초과면 설치한 내용을 유지해 같은 노드에서 다시 만들고, 사용자와 처리 기록에 알린다")
    void oomKeepsChanges() {
        restarter.handle(request, pod("OOMKilled", null, RECENT));

        RestartPodRequestDTO dto = startedWith();
        assertThat(dto.keepsChanges()).isTrue();
        assertThat(dto.imageId()).isNull();
        assertThat(userBody()).contains("메모리 한도를 넘어(OOM)", "그대로 유지됩니다", "/home/duong", "새 접속 포트");
        assertThat(Alerts.recorded(alarmService)).filteredOn(a -> a.contains("auto-restart.started")).hasSize(1);
        assertThat(Alerts.needsAction(alarmService)).isEmpty();
    }

    @Test
    @DisplayName("홈 밖 디스크 한도 초과로 퇴출되면 처음 상태로 다시 만들고, 홈 밖 데이터가 지워졌다고 알린다")
    void diskLimitResets() {
        restarter.handle(request, pod("Evicted", EvictionCause.POD_DISK_LIMIT, RECENT));

        assertThat(startedWith().keepsChanges()).isFalse();
        assertThat(userBody()).contains("디스크 한도를 넘어", "이미 지워져", "홈 디렉터리 아래에 두세요");
    }

    @Test
    @DisplayName("노드 메모리 부족으로 퇴출되면 처음 상태로 다시 만든다")
    void nodeMemoryResets() {
        restarter.handle(request, pod("Evicted", EvictionCause.NODE_MEMORY, RECENT));

        assertThat(startedWith().keepsChanges()).isFalse();
        assertThat(userBody()).contains("서버 전체 메모리가 부족해져", "보장량");
    }

    @Test
    @DisplayName("노드 디스크 부족·원인 불명 퇴출·오류 종료는 자동으로 다시 만들지 않는다")
    void otherReasonsAreLeftAlone() {
        restarter.handle(request, pod("Evicted", EvictionCause.NODE_DISK, RECENT));
        restarter.handle(request, pod("Evicted", EvictionCause.OTHER, RECENT));
        restarter.handle(request, pod("Error", null, RECENT));

        verify(podMigrationService, never()).startRestart(any(), any());
        verify(alarmService, never()).notifyUser(any(), any(), any(), any());
        assertThat(Alerts.needsAction(alarmService)).isEmpty();
    }

    @Test
    @DisplayName("같은 신청은 24시간 안에 다시 자동으로 만들지 않고 관리자에게 알린다")
    void onceIn24Hours() {
        restarter.handle(request, pod("OOMKilled", null, RECENT));
        restarter.handle(request, pod("OOMKilled", null, RECENT));

        verify(podMigrationService, times(1)).startRestart(any(), any());
        assertThat(Alerts.needsAction(alarmService)).filteredOn(a -> a.contains("auto-restart.skipped")).hasSize(1);
    }

    @Test
    @DisplayName("멈춘 지 오래됐거나 언제 멈췄는지 모르면 다시 만들지 않는다(admin_be 재시작 뒤 한꺼번에 만들지 않게)")
    void skipsOldOrUnknown() {
        restarter.handle(request, pod("OOMKilled", null, "2026-12-16T01:00:00Z"));
        restarter.handle(request, pod("OOMKilled", null, null));

        verify(podMigrationService, never()).startRestart(any(), any());
        assertThat(Alerts.needsAction(alarmService)).filteredOn(a -> a.contains("auto-restart.skipped")).hasSize(2);
    }

    @Test
    @DisplayName("시작하지 못하면 관리자에게 알리고, 기록을 풀어 다음 기회에 다시 할 수 있게 한다")
    void startFailureReleases() {
        doThrow(new BusinessException(ErrorCode.RESOURCE_NOT_FOUND))
                .when(podMigrationService).startRestart(eq(28L), any());

        restarter.handle(request, pod("OOMKilled", null, RECENT));

        assertThat(Alerts.needsAction(alarmService)).filteredOn(a -> a.contains("auto-restart.start-failed")).hasSize(1);
        verify(alarmService, never()).notifyUser(any(), any(), any(), any());
        assertThat(ledger.tryReserve(28L)).isTrue();
    }
}
