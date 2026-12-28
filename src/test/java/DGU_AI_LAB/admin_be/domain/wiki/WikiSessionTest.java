package DGU_AI_LAB.admin_be.domain.wiki;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.global.auth.jwt.JwtProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 보안 필터·경로 규칙·쿠키가 함께 맞아야 하므로 실제 서버로 확인한다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WikiSessionTest {

    private static final String OPEN = "/api/admin/wiki-session";
    private static final String SESSION = "/api/auth/wiki-session";

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtProvider jwtProvider;

    @AfterEach
    void tearDown() {
        userRepository.deleteAll();
    }

    @Test
    @DisplayName("관리자는 위키 경로에만 실리는 쿠키를 받고, 그 쿠키로 위키를 볼 수 있다")
    void admin_opensAndPasses() {
        ResponseEntity<String> opened = open(saveUser(Role.ADMIN));

        assertThat(opened.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        String setCookie = opened.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains("Path=/wiki", "Max-Age=28800", "HttpOnly", "Secure", "SameSite=Lax")
                .doesNotContain("Domain");
        assertThat(check(setCookie.split(";")[0])).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = "ADMIN", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("관리자가 아니면(LAB 관리자 포함) 쿠키를 받지 못한다")
    void nonAdmin_cannotOpen(Role role) {
        ResponseEntity<String> response = open(saveUser(role));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().get(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test
    @DisplayName("로그인하지 않으면 쿠키를 받지 못한다")
    void anonymous_cannotOpen() {
        ResponseEntity<String> response = restTemplate.postForEntity(OPEN, null, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("쿠키가 없으면 401이다")
    void check_withoutCookie() {
        assertThat(restTemplate.getForEntity(SESSION, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("로그인 토큰은 위키 쿠키로 통하지 않는다")
    void check_rejectsLoginTokens() {
        Long userId = saveUser(Role.ADMIN).getUserId();

        assertThat(check(cookie(jwtProvider.getIssueToken(userId, true)))).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(check(cookie(jwtProvider.getIssueToken(userId, false)))).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("위키 토큰으로는 다른 API를 부를 수 없다")
    void wikiToken_isNotAnAccessToken() {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(wikiToken(saveUser(Role.ADMIN)));

        ResponseEntity<String> response = restTemplate.exchange(
                "/api/users/me", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("만료된 쿠키는 401이다")
    void check_expired() {
        Long userId = saveUser(Role.ADMIN).getUserId();

        assertThat(check(cookie(jwtProvider.issueWikiToken(userId, Duration.ofSeconds(-1)))))
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("쿠키를 받은 뒤 관리자에서 내려가면 바로 403이다")
    void check_afterDemotion() {
        User user = saveUser(Role.ADMIN);
        String cookie = cookie(wikiToken(user));
        user.changeRole(Role.LAB_ADMIN);
        userRepository.save(user);

        assertThat(check(cookie)).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("쿠키를 받은 뒤 계정이 꺼지면 바로 401이다")
    void check_afterDeactivation() {
        User user = saveUser(Role.ADMIN);
        String cookie = cookie(wikiToken(user));
        user.deactivate();
        userRepository.save(user);

        assertThat(check(cookie)).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("쿠키를 받은 뒤 비밀번호를 바꾸면 그 쿠키는 401이다")
    void check_afterPasswordChange() {
        User user = saveUser(Role.ADMIN);
        String cookie = cookie(wikiToken(user));
        ReflectionTestUtils.setField(user, "passwordChangedAt", LocalDateTime.now().plusSeconds(5));
        userRepository.save(user);

        assertThat(check(cookie)).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("로그인이 끝난 뒤에도 쿠키를 지울 수 있다")
    void close_withoutLogin() {
        ResponseEntity<String> response = restTemplate.exchange(SESSION, HttpMethod.DELETE, HttpEntity.EMPTY, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                .startsWith("provi_wiki=;").contains("Path=/wiki", "Max-Age=0");
    }

    private ResponseEntity<String> open(User user) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwtProvider.getIssueToken(user.getUserId(), true));
        return restTemplate.exchange(OPEN, HttpMethod.POST, new HttpEntity<>(headers), String.class);
    }

    private HttpStatusCode check(String cookie) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.COOKIE, cookie);
        return restTemplate.exchange(SESSION, HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode();
    }

    private String wikiToken(User user) {
        return jwtProvider.issueWikiToken(user.getUserId(), Duration.ofHours(1));
    }

    private static String cookie(String token) {
        return "provi_wiki=" + token;
    }

    private User saveUser(Role role) {
        User user = User.builder()
                .email("user@dgu.ac.kr")
                .password("encoded")
                .name("사용자")
                .studentId("2021001234")
                .phone("010-1111-2222")
                .department("컴퓨터공학과")
                .build();
        user.changeRole(role);
        return userRepository.save(user);
    }
}
