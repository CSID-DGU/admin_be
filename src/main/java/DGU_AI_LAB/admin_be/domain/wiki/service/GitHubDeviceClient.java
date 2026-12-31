package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.config.RuntimeModeProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;

import static DGU_AI_LAB.admin_be.error.ErrorCode.*;

/** 공개 프로필만 확인한다. GitHub 토큰은 /user 호출 이후 보관하거나 브라우저에 보내지 않는다. */
@Component
class GitHubDeviceClient {
    record Device(String deviceCode, String userCode, int expiresIn, int interval) {}
    record Profile(long id, String login) {}
    record Poll(Profile profile, int backoff) {}

    private final String clientId;
    private final RestClient http;

    @Autowired
    GitHubDeviceClient(@Value("${WIKI_GITHUB_CLIENT_ID:}") String clientId, RuntimeModeProperties mode) {
        this(mode.shadow() ? "" : clientId.strip(), client());
    }

    GitHubDeviceClient(String clientId, RestClient http) {
        this.clientId = clientId;
        this.http = http;
    }

    private static RestClient client() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        return RestClient.builder().requestFactory(factory).defaultHeader("User-Agent", "Provi-Wiki").build();
    }

    boolean enabled() {
        return !clientId.isBlank();
    }

    Device begin() {
        JsonNode device = request(null);
        String code = device.path("device_code").asText("");
        String userCode = device.path("user_code").asText("");
        int expiresIn = device.path("expires_in").asInt();
        if (code.isBlank() || !userCode.matches("[A-Z0-9]{4}-[A-Z0-9]{4}") || expiresIn <= 0) {
            throw new BusinessException(GITHUB_UNAVAILABLE);
        }
        return new Device(code, userCode, Math.min(expiresIn, 900), Math.max(device.path("interval").asInt(), 5));
    }

    Poll poll(String deviceCode) {
        JsonNode response = request(deviceCode);
        return switch (response.path("error").asText("")) {
            case "authorization_pending" -> new Poll(null, 0);
            case "slow_down" -> new Poll(null, 5);
            case "expired_token", "incorrect_device_code" -> throw new BusinessException(GITHUB_LINK_EXPIRED);
            case "access_denied" -> throw new BusinessException(GITHUB_LINK_DENIED);
            case "" -> new Poll(profile(response.path("access_token").asText("")), 0);
            default -> throw new BusinessException(GITHUB_UNAVAILABLE);
        };
    }

    private JsonNode request(String deviceCode) {
        if (!enabled()) throw new BusinessException(GITHUB_UNAVAILABLE);
        var form = new LinkedMultiValueMap<String, String>();
        form.add("client_id", clientId);
        if (deviceCode != null) {
            form.add("device_code", deviceCode);
            form.add("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        }
        try {
            JsonNode response = http.post().uri(deviceCode == null
                            ? "https://github.com/login/device/code" : "https://github.com/login/oauth/access_token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(MediaType.APPLICATION_JSON)
                    .body(form).retrieve().body(JsonNode.class);
            if (response != null) return response;
        } catch (RestClientException ignored) {
            // GitHub 오류 본문은 토큰을 포함할 수 있어 전달하거나 기록하지 않는다.
        }
        throw new BusinessException(GITHUB_UNAVAILABLE);
    }

    private Profile profile(String token) {
        if (token.isBlank()) throw new BusinessException(GITHUB_UNAVAILABLE);
        try {
            JsonNode user = http.get().uri("https://api.github.com/user")
                    .headers(h -> h.setBearerAuth(token)).accept(MediaType.APPLICATION_JSON)
                    .retrieve().body(JsonNode.class);
            if (user != null && "User".equals(user.path("type").asText())) {
                long id = user.path("id").asLong();
                String login = user.path("login").asText("");
                if (id > 0 && login.matches("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,37}[a-zA-Z0-9])?")) {
                    return new Profile(id, login);
                }
            }
        } catch (RestClientException ignored) {
            // 응답 원문은 로그에도 남기지 않는다.
        }
        throw new BusinessException(GITHUB_UNAVAILABLE);
    }
}
