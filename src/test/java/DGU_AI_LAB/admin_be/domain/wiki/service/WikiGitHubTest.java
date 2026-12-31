package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.wiki.repository.WikiGitHubLinkRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpMethod.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@SpringBootTest
@AutoConfigureMockMvc
class WikiGitHubTest {
    private static final String ID = "a1b2".repeat(8);
    private static final String LINK = "https://gist.github.com/admin-one/" + ID;
    private static final String API = "https://api.github.com/gists/" + ID;
    @Autowired WikiGitHubLinkRepository links;
    @Autowired ObjectMapper json;
    private MockRestServiceServer server;
    private WikiGitHubService service;
    private final Clock clock = mock(Clock.class);

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        service = new WikiGitHubService(new GitHubGistClient(true, builder.build(), json), links, clock);
        time(0);
    }

    private void time(int second) {
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(second));
    }

    @AfterEach
    void tearDown() {
        links.deleteAll();
        server.verify();
    }

    private String body(String login, String code) {
        return """
            {"id":"%s","public":false,"owner":{"type":"User","login":"%s","id":123},
             "files":{"gistfile1.txt":{"truncated":false,"content":"%s\\n"}}}
            """.formatted(ID, login, code);
    }

    private void gist(String body) {
        server.expect(requestTo(API)).andExpect(method(GET)).andExpect(headerDoesNotExist("Authorization"))
                .andRespond(withSuccess(body, APPLICATION_JSON));
    }

    @Test
    void verifiedOwnerMustConfirmOnceAndCanUnlink() throws Exception {
        var challenge = service.start(10);
        UUID id = challenge.attempt();
        gist(body("admin-one", challenge.userCode()));
        assertThat(challenge.userCode()).doesNotContain(id.toString());
        assertThatThrownBy(() -> service.verify(11, id, LINK)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.confirm(10, id)).isInstanceOf(BusinessException.class);
        var result = service.verify(10, id, LINK + "#file-gistfile1-txt");
        assertThat(json.writeValueAsString(result)).isEqualTo("{\"login\":\"admin-one\"}");
        assertThat(service.status(10).login()).isNull();
        assertThatThrownBy(() -> service.confirm(11, id)).isInstanceOf(BusinessException.class);
        assertThat(service.confirm(10, id).login()).isEqualTo("admin-one");
        assertThat(links.findById(10L).orElseThrow().getGithubId()).isEqualTo(123);
        assertThat(service.status(11).login()).isNull();
        assertThatThrownBy(() -> service.confirm(10, id)).isInstanceOf(BusinessException.class);
        service.unlink(10);
        assertThat(service.status(10).login()).isNull();
    }

    @Test
    void editorIgnoresForgedIdentityAndReadsTheCurrentLinkAtSaveTime() throws Exception {
        var challenge = service.start(10);
        gist(body("real-owner", challenge.userCode()));
        service.verify(10, challenge.attempt(), LINK.replace("admin-one", "real-owner"));
        service.confirm(10, challenge.attempt());

        var client = RestClient.builder().baseUrl("http://127.0.0.1:18471");
        var writer = MockRestServiceServer.bindTo(client).build();
        var editor = new WikiEditor(true, mock(WikiLiveUpdates.class), links, client.build());
        CustomUserDetails actor = mock(CustomUserDetails.class);
        when(actor.getUserId()).thenReturn(10L);
        when(actor.getName()).thenReturn("Admin");
        var change = json.readValue("""
                {"page":"index.md","source":"body","summary":"","base":"mock",
                 "userId":999,"name":"other","githubId":999,"githubLogin":"spoof","email":"forged@test.test"}
                """, WikiEditor.Change.class);
        writer.expect(requestTo("http://127.0.0.1:18471/save"))
                .andExpect(jsonPath("$.githubId").value(123))
                .andExpect(jsonPath("$.githubLogin").value("real-owner"))
                .andExpect(jsonPath("$.name").value("Admin"))
                .andExpect(jsonPath("$.userId").value(10))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andRespond(withSuccess("{}", APPLICATION_JSON));
        writer.expect(requestTo("http://127.0.0.1:18471/save"))
                .andExpect(jsonPath("$.githubId").doesNotExist())
                .andExpect(jsonPath("$.githubLogin").doesNotExist())
                .andRespond(withSuccess("{}", APPLICATION_JSON));
        editor.save(change, actor);
        service.unlink(10);
        editor.save(change, actor);
        writer.verify();
    }

    @Test
    void githubIdCannotBeClaimedTwiceEvenIfRenamed() {
        var first = service.start(10);
        var next = service.start(11);
        gist(body("admin-one", first.userCode()));
        gist(body("renamed", next.userCode()));
        service.verify(10, first.attempt(), LINK);
        service.confirm(10, first.attempt());
        service.verify(11, next.attempt(), LINK.replace("admin-one","renamed"));
        assertThatThrownBy(() -> service.confirm(11, next.attempt())).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.GITHUB_LINK_CONFLICT);
        assertThat(links.count()).isOne();
    }

    @Test
    void attemptsExpireAndCancelOrReissueInvalidatesEarlierCode() {
        var cancelled = service.start(10);
        service.cancel(10, cancelled.attempt());
        assertThatThrownBy(() -> service.verify(10, cancelled.attempt(), LINK)).isInstanceOf(BusinessException.class);
        var stale = service.start(10);
        var latest = service.start(10);
        assertThat(latest.userCode()).isNotEqualTo(stale.userCode());
        assertThatThrownBy(() -> service.verify(10, stale.attempt(), LINK)).isInstanceOf(BusinessException.class);
        gist(body("admin-one", stale.userCode()));
        gist(body("admin-one", latest.userCode()));
        reject(latest, LINK, ErrorCode.GITHUB_GIST_CONTENT);
        reject(latest, LINK, ErrorCode.GITHUB_LINK_WAIT);
        time(3);
        service.verify(10, latest.attempt(), LINK);
        time(latest.expiresIn());
        assertThatThrownBy(() -> service.confirm(10, latest.attempt())).isInstanceOf(BusinessException.class);
        assertThat(links.count()).isZero();
    }

    @Test
    void onlyExactGistLinksAreAcceptedWithoutContactingOtherServers() {
        var flow = service.start(10);
        int seconds = 0;
        for (String url : new String[]{LINK.replace("https:", "http:"), LINK.replace(".com/", ".com.test/"),
                LINK.replace("github.com/", "github.com@elsewhere.invalid/"), LINK + "/raw", LINK + "?key=abc",
                "https://example.invalid/gist", LINK.replace("admin-one","..")}) {
            time(seconds += 3);
            reject(flow, url, ErrorCode.GITHUB_GIST_URL);
        }
    }

    @Test
    void publicGistRequiresNewCodeAndInvalidFilesNeverLink() {
        var first = service.start(10);
        var text = body("admin-one", first.userCode());
        gist(text.replace("public\":false", "public\":true"));
        gist(text.replace("admin-one","other"));
        gist(text.replace("\"truncated\":false", "\"truncated\":true"));
        gist(text.replace("\"files\":{", "\"files\":{\"extra\":{},"));
        gist(text.replace(ID, "0".repeat(32)));
        reject(first, LINK, ErrorCode.GITHUB_GIST_PUBLIC);
        reject(first, LINK, ErrorCode.GITHUB_LINK_EXPIRED);
        var next = service.start(10);
        time(3);
        reject(next, LINK, ErrorCode.GITHUB_GIST_URL);
        time(6);
        reject(next, LINK, ErrorCode.GITHUB_GIST_CONTENT);
        time(9);
        reject(next, LINK, ErrorCode.GITHUB_GIST_CONTENT);
        time(12);
        reject(next, LINK, ErrorCode.GITHUB_GIST_URL);
        assertThat(links.count()).isZero();
    }

    @Test
    void errorsAndOversizedGistsDoNotLeakDataOrCreateLinks() {
        var flow = service.start(10);
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(API)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        gist("x".repeat(150000));
        gist("not JSON");
        reject(flow, LINK, ErrorCode.GITHUB_GIST_NOT_FOUND);
        time(3);
        reject(flow, LINK, ErrorCode.GITHUB_GIST_LIMIT);
        time(6);
        reject(flow, LINK, ErrorCode.GITHUB_UNAVAILABLE);
        time(9);
        reject(flow, LINK, ErrorCode.GITHUB_GIST_CONTENT);
        time(12);
        reject(flow, LINK, ErrorCode.GITHUB_UNAVAILABLE);
        assertThat(links.count()).isZero();
    }

    private void reject(WikiGitHubService.Challenge flow, String url, ErrorCode error) {
        assertThatThrownBy(() -> service.verify(10, flow.attempt(), url))
                .isInstanceOf(BusinessException.class).extracting("errorCode").isEqualTo(error);
    }
}
