package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.wiki.repository.WikiGitHubLinkRepository;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WikiImageTest {
    private static final String PATH = "images/wiki-" + "a".repeat(32) + ".png";
    private static final String PAGE = "user/intro.md";
    private final WikiLiveUpdates live = new WikiLiveUpdates();
    private final RestClient.Builder client = RestClient.builder().baseUrl("http://127.0.0.1:18471");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(client).build();
    private final WikiGitHubLinkRepository links = mock(WikiGitHubLinkRepository.class);
    private final WikiEditor editor = new WikiEditor(true, live, links, client.build());
    private final CustomUserDetails actor = mock(CustomUserDetails.class);

    private WikiEditor.Change change(String name, String bytes) {
        return new WikiEditor.Change(PAGE, "base", "![사진](" + name + ")", "설명", Map.of(name, bytes));
    }

    @Test
    void picturesAndAuthenticatedIdentityTravelWithTheSaveOnly() {
        when(actor.getUserId()).thenReturn(9L);
        when(actor.getName()).thenReturn("테스트");
        server.expect(requestTo("http://127.0.0.1:18471/save"))
                .andExpect(jsonPath("$.userId").value(9))
                .andExpect(jsonPath("$.images['" + PATH + "']").value("YWJj"))
                .andRespond(withSuccess("""
                    {"page":"user/intro.md","blob":"blob","source":"![]","html":"<p></p>",
                     "commit":"sha","images":{"%s":"Y2xlYW4="}}
                    """.formatted(PATH), APPLICATION_JSON));
        var result = editor.save(change(PATH, "YWJj"), actor);
        assertThat(result.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(live.saved(PAGE, "base", "blob").images()).containsEntry(PATH, "Y2xlYW4=");
        var cache = new WikiDocumentCache(Clock.systemUTC(), 40);
        cache.remember(PAGE, "base", result.getBody());
        assertThat(cache.find(PAGE, "base", "blob")).isNull();
        server.verify();
    }

    @Test
    void rejectInvalidPathsOversizedPhotosAndPreviewUploads() {
        for (String name : new String[]{"../" + PATH, PATH + ".html", "images/logo.png", "images/wiki-x.svg"}) {
            assertThat(editor.save(change(name, "x"), actor).getStatusCode().value()).isEqualTo(400);
        }
        assertThat(editor.save(change(PATH, "A".repeat(950001)), actor).getStatusCode().value()).isEqualTo(413);
        assertThat(editor.preview(change(PATH, "YWJj")).getStatusCode().value()).isEqualTo(400);
        verifyNoInteractions(links);
        server.verify();
    }
}
