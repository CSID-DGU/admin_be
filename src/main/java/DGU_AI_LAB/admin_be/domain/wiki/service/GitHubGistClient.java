package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.config.RuntimeModeProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.regex.Pattern;

import static DGU_AI_LAB.admin_be.error.ErrorCode.*;

@Component
class GitHubGistClient {
    record Profile(long id, String login) {}

    private static final Pattern LINK = Pattern.compile(
            "https://gist\\.github\\.com/([a-zA-Z0-9](?:[a-zA-Z0-9-]{0,37}[a-zA-Z0-9])?)/([0-9a-f]{20,64})/?(?:#[^\\s]*)?");
    private static final int MAX_RESPONSE_BYTES = 128 * 1024;
    private final boolean enabled;
    private final RestClient http;
    private final ObjectMapper json;

    @Autowired
    GitHubGistClient(RuntimeModeProperties mode, ObjectMapper json) {
        this(!mode.shadow(), client(), json);
    }

    GitHubGistClient(boolean enabled, RestClient http, ObjectMapper json) {
        this.enabled = enabled;
        this.http = http;
        this.json = json;
    }

    private static RestClient client() {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(8));
        return RestClient.builder().requestFactory(factory)
                .defaultHeader("User-Agent", "Provi-Wiki")
                .defaultHeader("Accept", "application/vnd.github+json").build();
    }

    boolean enabled() {
        return enabled;
    }

    Profile verify(String url, String expected) {
        if (!enabled) throw new BusinessException(GITHUB_UNAVAILABLE);
        var link = LINK.matcher(url.strip());
        if (!link.matches()) throw new BusinessException(GITHUB_GIST_URL);
        String id = link.group(2);

        // 사용자 URL이나 raw_url로 직접 접속하지 않는다. 토큰 없이 GitHub API에서 한 번만 읽는다.
        try {
            return http.get().uri("https://api.github.com/gists/{id}", id).exchange((request, response) -> {
                int status = response.getStatusCode().value();
                if (status == 404 || status == 410) throw new BusinessException(GITHUB_GIST_NOT_FOUND);
                if (status == 403 || status == 429) throw new BusinessException(GITHUB_GIST_LIMIT);
                if (status != 200) throw new BusinessException(GITHUB_UNAVAILABLE);
                byte[] bytes = response.getBody().readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw new BusinessException(GITHUB_GIST_CONTENT);
                try {
                    return read(json.readTree(bytes), id, link.group(1), expected);
                } catch (IOException malformed) {
                    throw new BusinessException(GITHUB_UNAVAILABLE);
                }
            });
        } catch (RestClientException ignored) {
            // Gist 주소와 본문을 오류 메시지나 로그에 포함하지 않는다.
            throw new BusinessException(GITHUB_UNAVAILABLE);
        }
    }

    private Profile read(JsonNode gist, String id, String name, String expected) {
        if (gist == null || !id.equals(gist.path("id").asText())) throw new BusinessException(GITHUB_GIST_URL);
        if (!gist.path("public").isBoolean() || gist.path("public").booleanValue()) {
            throw new BusinessException(GITHUB_GIST_PUBLIC);
        }
        JsonNode owner = gist.path("owner");
        JsonNode number = owner.path("id");
        String login = owner.path("login").asText("");
        if (!number.isIntegralNumber() || !number.canConvertToLong() || number.longValue() <= 0
                || !"User".equals(owner.path("type").asText()) || !name.equalsIgnoreCase(login)
                || !login.matches("[a-zA-Z0-9-]{1,39}")) {
            throw new BusinessException(GITHUB_GIST_URL);
        }
        JsonNode files = gist.path("files");
        if (!files.isObject() || files.size() != 1 || gist.path("truncated").asBoolean()) {
            throw new BusinessException(GITHUB_GIST_CONTENT);
        }
        JsonNode file = files.elements().next();
        if (file.path("truncated").asBoolean() || !expected.equals(file.path("content").asText("").strip())) {
            throw new BusinessException(GITHUB_GIST_CONTENT);
        }
        return new Profile(number.longValue(), login);
    }
}
