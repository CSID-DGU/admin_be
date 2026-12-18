package DGU_AI_LAB.admin_be.domain.scheduler;

import DGU_AI_LAB.admin_be.domain.requests.entity.Status;
import DGU_AI_LAB.admin_be.domain.users.entity.PasswordResetRequest;
import DGU_AI_LAB.admin_be.domain.users.repository.PasswordResetRequestRepository;
import DGU_AI_LAB.admin_be.domain.users.service.PasswordResetService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 서버별로 저장한 시도만 진행한다. 단일 FARM 작업으로 추측하거나 다시 전송하지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordResetJobPoller {
    private final PasswordResetRequestRepository resetRepository;
    private final PasswordResetService passwordResetService;

    @Scheduled(fixedDelayString = "${operations.password.poll-ms:3000}")
    public void pollPasswordResets() {
        for (PasswordResetRequest reset : resetRepository.findAllByStatus(Status.PROCESSING)) {
            try {
                passwordResetService.advance(reset.getChangeRequest().getChangeRequestId());
            } catch (Exception e) {
                log.warn("비밀번호 서버별 작업 처리 실패: id={}", reset.getPasswordResetRequestId(), e);
            }
        }
    }
}
