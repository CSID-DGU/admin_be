package DGU_AI_LAB.admin_be.domain.scheduler;
import DGU_AI_LAB.admin_be.domain.requests.entity.*;
import DGU_AI_LAB.admin_be.domain.users.entity.PasswordResetRequest;
import DGU_AI_LAB.admin_be.domain.users.repository.PasswordResetRequestRepository;
import DGU_AI_LAB.admin_be.domain.users.service.PasswordResetService;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.mockito.Mockito.*;

class PasswordResetJobPollerTest {
    @Test void 한_신청의_오류가_다음_신청을_막지_않는다() {
        var repo = mock(PasswordResetRequestRepository.class);
        var service = mock(PasswordResetService.class);
        var first = mock(PasswordResetRequest.class);
        var second = mock(PasswordResetRequest.class);
        var c1 = mock(ChangeRequest.class);
        var c2 = mock(ChangeRequest.class);
        when(c1.getChangeRequestId()).thenReturn(1L);
        when(c2.getChangeRequestId()).thenReturn(2L);
        when(first.getChangeRequest()).thenReturn(c1);
        when(second.getChangeRequest()).thenReturn(c2);
        when(repo.findAllByStatus(Status.PROCESSING)).thenReturn(List.of(first, second));
        doThrow(new RuntimeException("offline")).when(service).advance(1L);
        new PasswordResetJobPoller(repo, service).pollPasswordResets();
        verify(service).advance(1L);
        verify(service).advance(2L);
    }
}
