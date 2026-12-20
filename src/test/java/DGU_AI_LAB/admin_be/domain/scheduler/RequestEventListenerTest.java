package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.support.Alerts;
import DGU_AI_LAB.admin_be.domain.alarm.service.AlarmService;
import DGU_AI_LAB.admin_be.global.event.RequestContainerDeletedEvent;
import DGU_AI_LAB.admin_be.global.event.RequestExpiredEvent;
import DGU_AI_LAB.admin_be.global.util.MessageUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import org.junit.jupiter.api.BeforeEach;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RequestEventListenerTest {

    @InjectMocks
    private RequestEventListener requestEventListener;

    @Mock
    private AlarmService alarmService;

    @Mock
    private MessageUtils messageUtils;

    private static final String SUBJECT = "[DGU AI LAB] 서버 계정 삭제 완료 안내";
    private static final String BODY    = "안녕하세요, 홍길동님. 서버 계정이 삭제되었습니다.";

    private static final RequestExpiredEvent EVENT = new RequestExpiredEvent(
            "홍길동", "hong@test.com", "user1", "server-lab",
            "pod-xxx", "ssh(30022)", "2025-12-31", "홈 안내");

    @BeforeEach
    void setUp() {
        when(messageUtils.get("notification.expired.detail.subject")).thenReturn(SUBJECT);
        when(messageUtils.getFor(any(), eq("notification.expired.detail.body"), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(BODY);
    }

    @Test
    @DisplayName("이벤트에 포함된 userName/userEmail로 사용자 알림을 전송한다")
    void handleExpiredEvent_sendsUserNotificationWithStringFields() {
        requestEventListener.handleExpiredEvent(EVENT);

        verify(alarmService).notifyUser(eq("홍길동"), eq("hong@test.com"), eq(SUBJECT), eq(BODY));
    }

    @Test
    @DisplayName("만료 안내 본문에 홈 디렉터리 안내를 넣는다")
    void handleExpiredEvent_passesHomeNoticeToBody() {
        requestEventListener.handleExpiredEvent(EVENT);

        verify(messageUtils).getFor("server-lab", "notification.expired.detail.body",
                "홍길동", "server-lab", "user1", "pod-xxx", "ssh(30022)", "2025-12-31", "홈 안내");
    }

    @Test
    @DisplayName("관리자 회수 안내 본문에 홈 디렉터리 안내를 넣는다")
    void handleContainerDeletedEvent_passesHomeNoticeToBody() {
        requestEventListener.handleContainerDeletedEvent(new RequestContainerDeletedEvent(
                "홍길동", "hong@test.com", "user1", "server-lab", "pod-xxx", "ssh(30022)", "홈 안내"));

        verify(messageUtils).getFor("server-lab", "notification.deleted.detail.body",
                "홍길동", "server-lab", "user1", "pod-xxx", "ssh(30022)", "홈 안내");
    }

    @Test
    @DisplayName("정리했다는 기록을 관리자 알림 채널에 남긴다")
    void handleExpiredEvent_sendsAdminNotificationWithServerName() {
        requestEventListener.handleExpiredEvent(EVENT);

        assertThat(Alerts.recorded(alarmService))
                .containsExactly("notification.admin.delete.success server-lab user1 server-lab");
        assertThat(Alerts.needsAction(alarmService)).isEmpty();
    }
}
