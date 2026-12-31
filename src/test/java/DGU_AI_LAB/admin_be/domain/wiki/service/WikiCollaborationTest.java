package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetailsService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class WikiCollaborationTest {
    private static final String PAGE = "user/index.md";
    private final ObjectMapper json = new ObjectMapper();
    private final WikiEditor editor = mock(WikiEditor.class);
    private final WikiDraftStore store = mock(WikiDraftStore.class);
    private final CustomUserDetailsService users = mock(CustomUserDetailsService.class);
    private final WikiCollaboration server = new WikiCollaboration(editor, store, users, json);
    private final Map<String, List<JsonNode>> output = new HashMap<>();

    private WikiEditor.Document doc(String base, String source) {
        return new WikiEditor.Document(PAGE, base, source, "<p>text</p>", "commit", null, Map.of());
    }

    @BeforeEach
    void setup() {
        when(editor.read(PAGE, null, null)).thenReturn(ResponseEntity.ok(doc("base", "initial")));
        when(editor.merge(Map.of("source", "initial"))).thenReturn(new WikiEditor.Merge("initial", "S0"));
        when(editor.merge(Map.of("state", "S0", "delta", "a"))).thenReturn(new WikiEditor.Merge("A", "S1"));
        when(editor.merge(Map.of("state", "S1", "delta", "b"))).thenReturn(new WikiEditor.Merge("AB", "S2"));
    }

    private WebSocketSession open(long id) throws Exception {
        var user = mock(User.class);
        when(user.getRole()).thenReturn(Role.ADMIN);
        when(user.getUserId()).thenReturn(id);
        when(user.getName()).thenReturn("admin" + id);
        when(users.loadUserEntityById(id)).thenReturn(user);
        var session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(UUID.randomUUID().toString());
        var messages = new ArrayList<JsonNode>();
        output.put(session.getId(), messages);
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(Map.of("actor", new WikiCollaboration.Actor(
                id, "admin" + id, Instant.now(), Instant.now().plusSeconds(60))));
        doAnswer(call -> {
            if (call.getArgument(0) instanceof TextMessage msg) messages.add(json.readTree(msg.getPayload()));
            return null;
        }).when(session).sendMessage(any());
        server.afterConnectionEstablished(session);
        send(session, Map.of("type", "join", "page", PAGE, "name", "fake"));
        return session;
    }

    private List<JsonNode> messages(WebSocketSession s) { return output.get(s.getId()); }

    private JsonNode send(WebSocketSession s, Map<String, Object> data) throws Exception {
        var list = messages(s);
        var body = new HashMap<>(data);
        if (!list.isEmpty()) body.put("id", list.get(0).get("id").asText());
        server.handleTextMessage(s, new TextMessage(json.writeValueAsString(body)));
        return list.get(list.size()-1);
    }

    @Test
    void mergesAndCreditsOnlyAuthenticatedContributors() throws Exception {
        var one = open(1);
        var two = open(2);
        var viewer = open(3);
        assertThat(messages(viewer).get(1).toString()).doesNotContain("fake");
        send(one, Map.of("type", "cursor", "cursor", Map.of()));
        verify(store, never()).store(any(), any(), any(), anyBoolean());
        send(one, Map.of("type", "update", "delta", "a", "userId", 900));
        var event = send(two, Map.of("type", "update", "delta", "b"));
        assertThat(messages(viewer)).contains(event);
        verify(store, times(2)).store(eq(PAGE), any(), any(), anyBoolean());
        when(editor.save(any(), any(), anyMap())).thenReturn(ResponseEntity.ok(doc("next", "AB")));
        var result = send(viewer, Map.of("type", "publish", "version", 2, "base", "base", "source", "spoof"));
        assertThat(result.path("type").asText()).isEqualTo("published");
        verify(editor).save(argThat(change -> change.source().equals("AB")), any(),
                eq(Map.of(1L, "admin1", 2L, "admin2")));
        verify(store).remove(PAGE);
    }

    @Test
    void rejectsStalePublishAndNeverDiscardsAnotherAuthorsWork() throws Exception {
        var one = open(1);
        var two = open(2);
        send(one, Map.of("type", "update", "delta", "a"));
        var old = send(two, Map.of("type", "publish", "version", 0, "base", "base"));
        assertThat(old.path("type").asText()).isEqualTo("error");
        server.afterConnectionClosed(one, CloseStatus.NORMAL);
        var discard = send(two, Map.of("type", "discard", "version", 1));
        assertThat(discard.path("type").asText()).isEqualTo("error");
        verify(editor, never()).save(any(), any(), anyMap());
        verify(store, never()).remove(any());
    }

    @Test
    void restoresCheckpointAndRejectsRevokedUser() throws Exception {
        var draft = new WikiDraftStore.Draft("draft", "base", 5, "shared", "restored", Map.of(1L, "admin1"));
        when(store.load(PAGE)).thenReturn(Optional.of(new WikiDraftStore.Saved(draft, Map.of())));
        var s = open(1);
        assertThat(messages(s).get(0).path("state").asText()).isEqualTo("shared");
        when(users.loadUserEntityById(1L).getRole()).thenReturn(Role.USER);
        server.heartbeat();
        verify(s).close(CloseStatus.POLICY_VIOLATION);
    }
}
