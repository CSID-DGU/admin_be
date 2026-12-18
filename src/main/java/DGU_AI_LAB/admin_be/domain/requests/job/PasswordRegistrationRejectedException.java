package DGU_AI_LAB.admin_be.domain.requests.job;

import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;

/** Guarded endpoint rejected input/auth/path before registration; never used for 409/5xx/timeouts. */
public class PasswordRegistrationRejectedException extends BusinessException {
    public PasswordRegistrationRejectedException() {
        super("비밀번호 작업이 등록 전에 거절되었습니다.", ErrorCode.UBUNTU_PASSWORD_CHANGE_FAILED);
    }
}
