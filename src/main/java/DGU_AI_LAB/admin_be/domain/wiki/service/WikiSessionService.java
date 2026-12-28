package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.error.exception.UnauthorizedException;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetailsService;
import DGU_AI_LAB.admin_be.global.auth.jwt.JwtProvider;
import io.jsonwebtoken.Claims;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * 관리자 위키(/wiki/)를 볼 수 있는지 판단한다.
 * 위키는 화면 이동으로 열려 Authorization 헤더가 실리지 않으므로, 위키에서만 통하는 토큰을 쿠키로 준다.
 */
@Service
@RequiredArgsConstructor
public class WikiSessionService {

    public static final Duration LIFETIME = Duration.ofHours(8);

    private final JwtProvider jwtProvider;
    private final CustomUserDetailsService customUserDetailsService;

    public String issue(Long userId) {
        return jwtProvider.issueWikiToken(userId, LIFETIME);
    }

    /** 발급 뒤에 등급이 내려가거나 계정이 꺼지거나 비밀번호가 바뀌면 바로 막히도록, 요청마다 지금의 사용자 정보로 확인한다. */
    public void requireAdmin(String wikiToken) {
        Claims claims = jwtProvider.parseWikiToken(wikiToken);
        User user = customUserDetailsService.loadUserEntityById(Long.valueOf(claims.getSubject()));
        if (user.isTokenIssuedBeforePasswordChange(claims.getIssuedAt().toInstant())) {
            throw new UnauthorizedException(ErrorCode.INVALID_ACCESS_TOKEN_VALUE);
        }
        if (user.getRole() != Role.ADMIN) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }
    }
}
