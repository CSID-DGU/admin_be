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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpMethod.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@SpringBootTest
@AutoConfigureMockMvc
class WikiGitHubTest {
    private static final String TOKEN = "https://github.com/login/oauth/access_token";
    @Autowired WikiGitHubLinkRepository links;
    @Autowired ObjectMapper json;
    private MockRestServiceServer server;
    private WikiGitHubService service;
    private final Clock clock = mock(Clock.class);

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        service = new WikiGitHubService(new GitHubDeviceClient("provi", builder.build()), links, clock);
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

    private void device() {
        server.expect(requestTo("https://github.com/login/device/code")).andExpect(method(POST))
                .andExpect(content().string("client_id=provi"))
                .andRespond(withSuccess("""
                    {"device_code":"server-only","user_code":"ABCD-EFGH","expires_in":900,"interval":5}
                    """, APPLICATION_JSON));
    }

    private void token(String body) {
        server.expect(requestTo(TOKEN)).andExpect(method(POST))
                .andExpect(content().string("client_id=provi&device_code=server-only&grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"))
                .andRespond(withSuccess(body, APPLICATION_JSON));
    }

    private void approved(String login) {
        token("{\"access_token\":\"private-token\"}");
        server.expect(requestTo("https://api.github.com/user")).andExpect(method(GET))
                .andExpect(header("Authorization", "Bearer private-token"))
                .andRespond(withSuccess("""
                    {"type":"User","id":123,"login":"%s","email":"private@example.com"}
                    """.formatted(login), APPLICATION_JSON));
    }

    @Test
    void verifiedOwnerMustConfirmOnceAndCanUnlink() throws Exception {
        device();
        token("{\"error\":\"authorization_pending\"}");
        token("{\"error\":\"slow_down\"}");
        approved("admin-one");
        var challenge = service.start(10);
        assertThat(json.writeValueAsString(challenge)).contains("ABCD-EFGH").doesNotContain("server-only");
        UUID id = challenge.attempt();
        assertThatThrownBy(() -> service.poll(11, id)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.confirm(10, id)).isInstanceOf(BusinessException.class);
        assertThat(service.poll(10, id).login()).isNull();
        time(5);
        assertThat(service.poll(10, id).interval()).isEqualTo(5);
        time(10);
        assertThat(service.poll(10, id).interval()).isEqualTo(10);
        time(15);
        assertThat(service.poll(10, id).login()).isNull();
        time(20);
        var result = service.poll(10, id);
        assertThat(json.writeValueAsString(result)).doesNotContain("private", "server-only", "123");
        assertThat(result.login()).isEqualTo("admin-one");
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
        device();
        approved("real-owner");
        UUID flow = service.start(10).attempt();
        time(5);
        service.poll(10, flow);
        service.confirm(10, flow);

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
        device();
        approved("admin-one");
        device();
        approved("admin-renamed");
        var first = service.start(10).attempt();
        time(5);
        service.poll(10, first);
        service.confirm(10, first);
        var next = service.start(11).attempt();
        time(10);
        service.poll(11, next);
        assertThatThrownBy(() -> service.confirm(11, next)).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.GITHUB_LINK_CONFLICT);
        assertThat(links.count()).isOne();
    }

    @Test
    void cancelledDeniedOrExpiredAttemptsCannotBeReused() {
        device();
        device();
        token("{\"error\":\"access_denied\"}");
        device();
        approved("valid-user");
        var cancelled = service.start(10).attempt();
        service.cancel(10, cancelled);
        assertThatThrownBy(() -> service.poll(10, cancelled)).isInstanceOf(BusinessException.class);
        var denied = service.start(10).attempt();
        time(5);
        assertThatThrownBy(() -> service.poll(10, denied)).isInstanceOf(BusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.GITHUB_LINK_DENIED);
        assertThatThrownBy(() -> service.confirm(10, denied)).isInstanceOf(BusinessException.class);
        var expired = service.start(10).attempt();
        time(10);
        service.poll(10, expired);
        time(905);
        assertThatThrownBy(() -> service.confirm(10, expired)).isInstanceOf(BusinessException.class);
        assertThat(links.count()).isZero();
    }
}
