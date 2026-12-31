package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments;
import DGU_AI_LAB.admin_be.domain.wiki.repository.WikiGitHubLinkRepository;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.config.RuntimeModeProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.List;

/** Provi가 작성자를 확인한다. Git 쓰기 키는 같은 Pod의 편집기 컨테이너에만 있다. */
@Service
public class WikiEditor {
    public record Change(
            @NotBlank @Size(max = 500) @Pattern(regexp = WikiComments.PAGE) String page,
            @NotBlank @Pattern(regexp = "[0-9a-f]{40}") String base,
            @NotBlank @Size(max = 256000) String source,
            @Size(max = 100) String summary,
            @Size(max = 8) Map<String, String> images) {}
    public record Document(String page, String blob, String source, String html, String commit, String message,
                           Map<String, String> images) {}
    private record Save(String page, String base, String source, String summary, Long userId, String name,
                        Long githubId, String githubLogin, Map<String, String> images,
                        List<Credit> contributors) {}
    private record Credit(Long userId, String name, Long githubId, String githubLogin) {}
    record Merge(String source, String state) {}

    // PNG/JPEG 파일명은 편집기가 생성한다. 디렉터리나 임의의 Git 경로를 입력받지 않는다.
    private static final java.util.regex.Pattern IMAGE = java.util.regex.Pattern.compile(
            "images/wiki-[0-9a-f]{32}\\.(?:png|jpg)");
    private static final int MAX_IMAGE_CHARS = 950_000;

    private final RestClient client;
    private final WikiLiveUpdates updates;
    private final WikiGitHubLinkRepository links;
    private final boolean enabled;

    @Autowired
    public WikiEditor(@Value("${wiki.editor.enabled:false}") boolean enabled,
                      RuntimeModeProperties mode, WikiLiveUpdates updates, WikiGitHubLinkRepository links) {
        this(enabled && !mode.shadow(), updates, links, client());
    }

    WikiEditor(boolean enabled, WikiLiveUpdates updates, WikiGitHubLinkRepository links, RestClient client) {
        this.links = links;
        this.enabled = enabled;
        this.updates = updates;
        this.client = client;
    }

    private static RestClient client() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(55));
        return RestClient.builder().requestFactory(factory).baseUrl("http://127.0.0.1:18471").build();
    }

    public ResponseEntity<Document> read(String page, String base, String version) {
        // 알림을 받은 탭만 저장 결과를 공유한다. 직접 편집을 시작할 때는 항상 Git 원본을 읽는다.
        if (enabled && base != null && version != null) {
            Document saved = updates.saved(page, base, version);
            if (saved != null) return ResponseEntity.ok(saved);
        }
        return send("/read", Map.of("page", page));
    }

    public ResponseEntity<Document> preview(Change change) {
        if (change.images() != null && !change.images().isEmpty()) return ResponseEntity.badRequest().build();
        return send("/preview", change);
    }

    Merge merge(Map<String, String> change) {
        if (!enabled) throw new IllegalStateException("Wiki editor is disabled");
        return client.post().uri("/merge").contentType(MediaType.APPLICATION_JSON)
                .body(change).retrieve().body(Merge.class);
    }

    private Credit credit(Long id, String name) {
        var link = links.findById(id).orElse(null);
        return new Credit(id, name, link == null ? null : link.getGithubId(), link == null ? null : link.getLogin());
    }

    public ResponseEntity<Document> save(Change change, CustomUserDetails actor) {
        return save(change, actor, Map.of());
    }

    ResponseEntity<Document> save(Change change, CustomUserDetails actor, Map<Long, String> authors) {
        Map<String, String> images = change.images() == null ? Map.of() : change.images();
        if (!validImages(images)) return ResponseEntity.badRequest().build();
        if (images.values().stream().mapToInt(String::length).sum() > MAX_IMAGE_CHARS) {
            return ResponseEntity.status(413).build();
        }
        Credit publisher = credit(actor.getUserId(), actor.getName());
        List<Credit> contributors = authors.entrySet().stream()
                .map(e -> e.getKey().equals(actor.getUserId()) ? publisher : credit(e.getKey(), e.getValue())).toList();
        ResponseEntity<Document> response = send("/save", new Save(change.page(), change.base(),
                change.source(), change.summary(), publisher.userId(), publisher.name(),
                publisher.githubId(), publisher.githubLogin(), images, contributors));
        if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
            updates.documentChanged(change.page(), change.base(), response.getBody());
        }
        return response;
    }

    static boolean validImages(Map<String, String> images) {
        if (images.size() > 8) return false;
        for (var image : images.entrySet()) {
            if (!IMAGE.matcher(image.getKey()).matches() || image.getValue() == null || image.getValue().isBlank()) {
                return false;
            }
        }
        return true;
    }

    private ResponseEntity<Document> send(String path, Object body) {
        if (!enabled) return ResponseEntity.status(503).build();
        try {
            Document result = client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .body(body).retrieve().body(Document.class);
            if (result == null) return ResponseEntity.status(502).build();
            return ResponseEntity.ok(result);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            if (status == 413) return ResponseEntity.status(413).build();
            if (status == 400 || status == 404 || status == 409 || status == 422) {
                return ResponseEntity.status(status).body(e.getResponseBodyAs(Document.class));
            }
            return ResponseEntity.status(502).build();
        } catch (RestClientException e) {
            return ResponseEntity.status(503).build();
        }
    }
}
