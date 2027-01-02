package DGU_AI_LAB.admin_be.domain.alarm.service;

import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO;
import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO.DirUsage;
import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO.Level;
import DGU_AI_LAB.admin_be.domain.requests.entity.Request;
import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.requests.repository.RequestRepository;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.util.MessageUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PodDiskUsageNoticeServiceTest {

    private static final long GIB = 1024L * 1024 * 1024;

    private RequestRepository requestRepository;
    private AlarmService alarmService;
    private PodDiskUsageNoticeService service;

    @BeforeEach
    void setUp() {
        ResourceBundleMessageSource bundle = new ResourceBundleMessageSource();
        bundle.setBasename("messages");
        bundle.setDefaultEncoding("UTF-8");
        requestRepository = mock(RequestRepository.class);
        alarmService = mock(AlarmService.class);
        service = new PodDiskUsageNoticeService(requestRepository, new MessageUtils(bundle), alarmService);
    }

    private Request request(Status status) {
        User user = mock(User.class);
        when(user.getName()).thenReturn("홍길동");
        when(user.getEmail()).thenReturn("user@example.com");
        Request request = mock(Request.class);
        when(request.getStatus()).thenReturn(status);
        when(request.getUser()).thenReturn(user);
        when(request.getServerName()).thenReturn("LAB");
        when(request.getNodeName()).thenReturn("lab10");
        when(request.getUbuntuUsername()).thenReturn("gildong");
        when(requestRepository.findById(24L)).thenReturn(Optional.of(request));
        return request;
    }

    @Test
    void 경고를_사용량과_큰_폴더와_함께_DM과_메일로_보낸다() {
        request(Status.FULFILLED);
        PodDiskUsageNoticeDTO notice = new PodDiskUsageNoticeDTO(Level.WARNING, 36 * GIB, 50 * GIB,
                List.of(new DirUsage("/var/tmp/openresearch", 15 * GIB), new DirUsage("/tmp", GIB / 2)), null);

        assertThat(service.notifyDiskUsage("LAB", 24L, notice)).isTrue();

        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(alarmService).notifyUser(eq("홍길동"), eq("user@example.com"), subject.capture(), body.capture(), eq(false));
        verify(alarmService, never()).recordLog(anyString(), org.mockito.ArgumentMatchers.any(Object[].class));
        assertThat(subject.getValue()).contains("주의", "72%").doesNotContain("긴급");
        assertThat(body.getValue())
                .contains("홍길동님", "LAB (lab10)", "gildong", "36.0GB / 한도 50.0GB (72%)")
                .contains("/var/tmp/openresearch : 15.0GB", "/tmp : 0.5GB", "/home/gildong")
                .doesNotContain("[[INQUIRY_FORM_URL]]").doesNotContain("{");
    }

    @Test
    void 긴급_단계는_제목과_첫_문장이_다르다() {
        request(Status.FULFILLED);
        service.notifyDiskUsage("LAB", 24L, new PodDiskUsageNoticeDTO(Level.CRITICAL, 46 * GIB, 50 * GIB, null, null));

        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(alarmService).notifyUser(anyString(), anyString(), subject.capture(), body.capture(), eq(false));
        assertThat(subject.getValue()).contains("긴급", "92%");
        verify(alarmService).recordLog("notification.disk-usage.admin", "LAB", "lab10", 24L, subject.getValue());
        assertThat(body.getValue()).contains("바로 멈춥니다", "(확인하지 못했습니다)");
    }

    @Test
    void 긴급에서_정상으로_복귀하면_관리자에게도_한번만_안내한다() {
        request(Status.FULFILLED);
        service.notifyDiskUsage("LAB", 24L,
                new PodDiskUsageNoticeDTO(Level.NORMAL, 30 * GIB, 50 * GIB, null, Level.CRITICAL));
        String subject = "[Provi] (긴급 해제 · 긴급 → 정상) 컨테이너 홈 밖 디스크 사용량이 60%입니다";
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(alarmService).notifyUser(anyString(), anyString(), eq(subject), body.capture(), eq(false));
        assertThat(body.getValue()).contains("정상 범위").doesNotContain("정리 방법", "많이 쓰는 폴더");
        verify(alarmService).recordLog("notification.disk-usage.admin", "LAB", "lab10", 24L, subject);
    }

    @Test
    void 끝난_신청에는_보내지_않는다() {
        request(Status.DENIED);
        assertThat(service.notifyDiskUsage("LAB", 24L,
                new PodDiskUsageNoticeDTO(Level.WARNING, 36 * GIB, 50 * GIB, List.of(), null))).isFalse();
        verify(alarmService, never()).notifyUser(anyString(), anyString(), anyString(), anyString(), eq(false));
    }

    @Test
    void 다른_클러스터_신청에는_발송하지_않는다() {
        request(Status.FULFILLED);
        assertThatThrownBy(() -> service.notifyDiskUsage("FARM", 24L,
                new PodDiskUsageNoticeDTO(Level.WARNING, 1L, 2L, null, null))).isInstanceOf(BusinessException.class);
        verify(alarmService, never()).notifyUser(anyString(), anyString(), anyString(), anyString(), eq(false));
    }

    @Test
    void 없는_신청이면_예외() {
        when(requestRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.notifyDiskUsage("LAB", 99L,
                new PodDiskUsageNoticeDTO(Level.WARNING, 1L, 2L, null, null))).isInstanceOf(BusinessException.class);
    }
}
