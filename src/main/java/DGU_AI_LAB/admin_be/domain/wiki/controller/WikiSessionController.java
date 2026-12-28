package DGU_AI_LAB.admin_be.domain.wiki.controller;

import DGU_AI_LAB.admin_be.domain.wiki.controller.docs.WikiSessionApi;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiSessionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

@RestController
@RequiredArgsConstructor
public class WikiSessionController implements WikiSessionApi {

    static final String COOKIE_NAME = "provi_wiki";

    private final WikiSessionService wikiSessionService;

    @Override
    @PostMapping("/api/admin/wiki-session")
    public ResponseEntity<Void> open(@AuthenticationPrincipal(expression = "userId") Long userId) {
        return withCookie(wikiSessionService.issue(userId), WikiSessionService.LIFETIME);
    }

    @Override
    @GetMapping("/api/auth/wiki-session")
    public ResponseEntity<Void> check(@CookieValue(name = COOKIE_NAME, required = false) String wikiToken) {
        // 쿠키 없이 위키 주소를 여는 것은 흔한 일이라, 예외로 던져 경고 로그를 쌓지 않는다.
        if (wikiToken == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        wikiSessionService.requireAdmin(wikiToken);
        return ResponseEntity.noContent().build();
    }

    @Override
    @DeleteMapping("/api/auth/wiki-session")
    public ResponseEntity<Void> close() {
        return withCookie("", Duration.ZERO);
    }

    /** 쿠키는 포트를 가리지 않아 같은 IP의 사용자 컨테이너에도 실릴 수 있다. 그래서 로그인 토큰이 아니라 위키 전용 토큰만 담는다. */
    private static ResponseEntity<Void> withCookie(String value, Duration maxAge) {
        ResponseCookie cookie = ResponseCookie.from(COOKIE_NAME, value)
                .path("/wiki")
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .maxAge(maxAge)
                .build();
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie.toString()).build();
    }
}
