package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.wiki.repository.WikiGitHubLinkRepository;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class WikiDocumentCacheTest {
    private static final String PAGE = "system/index.md";

    @Test
    void sixReadersShareOneSuccessfulSaveWithoutMoreGitReads() {
        var live = new WikiLiveUpdates();
        var client = RestClient.builder().baseUrl("http://127.0.0.1:18471");
        var server = MockRestServiceServer.bindTo(client).build();
        var links = mock(WikiGitHubLinkRepository.class);
        when(links.findById(1L)).thenReturn(Optional.empty());
        var editor = new WikiEditor(true, live, links, client.build());
        var actor = mock(CustomUserDetails.class);
        when(actor.getUserId()).thenReturn(1L);
        when(actor.getName()).thenReturn("테스트");
        String initial = ((WikiLiveUpdates.Version) live.watch(PAGE, "").getResult()).cursor();
        var readers = IntStream.range(0, 6).mapToObj(i -> live.watch(PAGE, initial)).toList();
        server.expect(requestTo("http://127.0.0.1:18471/save")).andRespond(withSuccess("""
                {"page":"system/index.md","blob":"new","source":"# 제목","html":"<h1>제목</h1>","commit":"abc"}
                """, APPLICATION_JSON));
        server.expect(requestTo("http://127.0.0.1:18471/read"))
                .andRespond(withSuccess("{\"blob\":\"remote\"}", APPLICATION_JSON));
        var saved = editor.save(new WikiEditor.Change(PAGE, "old", "# 제목", "", null), actor).getBody();
        for (var reader : readers) {
            var change = (WikiLiveUpdates.Version) reader.getResult();
            assertThat(change.document()).isEqualTo("new");
            assertThat(editor.read(PAGE, "old", change.document()).getBody()).isSameAs(saved);
        }
        assertThat(editor.read(PAGE, null, null).getBody().blob()).isEqualTo("remote");
        server.verify();
    }

    @Test
    void missesDoNotReturnUnrelatedOrSupersededDocuments() {
        var cache = new WikiDocumentCache(Clock.systemUTC(), 1000);
        cache.remember(PAGE, "a", doc("b"));
        cache.remember(PAGE, "b", doc("c"));
        assertThat(cache.find(PAGE, "a", "c")).isEqualTo(doc("c"));
        assertThat(cache.find(PAGE, "b", "c")).isEqualTo(doc("c"));
        assertThat(cache.find(PAGE, "a", "b")).isNull();
        assertThat(cache.find("elsewhere.md", "b", "c")).isNull();
        assertThat(cache.find(PAGE, "unseen", "c")).isNull();
        cache.remember(PAGE, "external", doc("d"));
        assertThat(cache.find(PAGE, "a", "d")).isNull();
    }

    @Test
    void expiredAndOversizedDocumentsAreEvicted() {
        var clock = mock(Clock.class);
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var cache = new WikiDocumentCache(clock, 8);
        cache.remember(PAGE, "a", doc("b"));
        assertThat(cache.find(PAGE, "a", "b")).isNotNull();
        cache.remember("other.md", "a", doc("c"));
        assertThat(cache.find(PAGE, "a", "b")).isNull();
        cache.remember("other.md", "c", doc("oversized"));
        assertThat(cache.find("other.md", "a", "c")).isNull();
        assertThat(cache.find("other.md", "c", "oversized")).isNull();
        cache.remember(PAGE, "b", doc("c"));
        when(clock.instant()).thenReturn(Instant.EPOCH.plusSeconds(600));
        assertThat(cache.find(PAGE, "b", "c")).isNull();
    }

    private WikiEditor.Document doc(String value) {
        return new WikiEditor.Document(PAGE, value, value, value + "!", "sha", null, null);
    }
}
