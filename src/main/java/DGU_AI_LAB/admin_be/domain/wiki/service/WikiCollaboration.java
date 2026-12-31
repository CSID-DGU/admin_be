package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiDraftStore.Draft;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetailsService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.socket.*;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

/** The single Admin BE serializes edits per document. Only acknowledged checkpoints are broadcast. */
@Component
@RequiredArgsConstructor
public class WikiCollaboration extends TextWebSocketHandler implements SubProtocolCapable {
    record Actor(long id, String name, Instant issued, Instant expires) {}
    private static final Pattern PAGE = Pattern.compile(WikiComments.PAGE);
    private final WikiEditor editor;
    private final WikiDraftStore store;
    private final CustomUserDetailsService users;
    private final ObjectMapper json;
    private final ConcurrentMap<String, Room> rooms = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Peer> sockets = new ConcurrentHashMap<>();

    private static final class Peer {
        final String id = UUID.randomUUID().toString();
        final WebSocketSession socket;
        final Actor actor;
        volatile Room room;
        volatile long lastSeen = System.currentTimeMillis();
        JsonNode cursor = NullNode.instance;

        Peer(WebSocketSession session, Actor actor) {
            this.socket = new ConcurrentWebSocketSessionDecorator(session, 7000, 4_000_000);
            this.actor = actor;
        }

        void send(TextMessage message) {
            try {
                if (socket.isOpen()) socket.sendMessage(message);
            } catch (IOException | RuntimeException e) { close(CloseStatus.SERVER_ERROR); }
        }

        void close(CloseStatus status) {
            try { socket.close(status); } catch (IOException ignored) {}
        }
    }

    private static final class Room {
        final String page;
        final Map<String, Peer> members = new LinkedHashMap<>();
        WikiEditor.Document git;
        Draft draft;
        Map<String, String> images = Map.of();

        Room(String page) { this.page = page; }

        void broadcast(TextMessage message) {
            for (Peer peer : List.copyOf(members.values())) peer.send(message);
        }
    }

    @Override
    public List<String> getSubProtocols() { return List.of("provi-wiki-v1"); }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        var actor = (Actor) session.getAttributes().get("actor");
        if (actor == null || sockets.size() >= 64) {
            new Peer(session, actor).close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        session.setTextMessageSizeLimit(1_600_000);
        sockets.put(session.getId(), new Peer(session, actor));
    }

    private CustomUserDetails admin(Actor actor) {
        if (!actor.expires.isAfter(Instant.now())) throw new SecurityException();
        var user = users.loadUserEntityById(actor.id);
        if (user.getRole() != Role.ADMIN || user.isTokenIssuedBeforePasswordChange(actor.issued)) {
            throw new SecurityException();
        }
        return new CustomUserDetails(user);
    }

    @Scheduled(fixedDelay = 15000)
    public void heartbeat() {
        for (Peer peer : sockets.values()) {
            if (System.currentTimeMillis() - peer.lastSeen > 65000) {
                peer.close(CloseStatus.GOING_AWAY);
                continue;
            }
            try {
                admin(peer.actor);
                peer.socket.sendMessage(new PingMessage());
            } catch (Exception e) { peer.close(CloseStatus.POLICY_VIOLATION); }
        }
    }

    @Override
    protected void handlePongMessage(WebSocketSession session, PongMessage message) {
        var peer = sockets.get(session.getId());
        if (peer != null) peer.lastSeen = System.currentTimeMillis();
    }

    private TextMessage frame(Object value) throws IOException {
        return new TextMessage(json.writeValueAsString(value));
    }

    private void error(Peer peer, String message, boolean retry) throws IOException {
        peer.send(frame(Map.of("type", "error", "message", message, "retry", retry)));
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        var peer = sockets.get(session.getId());
        if (peer == null) return;
        try {
            if (!peer.actor.expires.isAfter(Instant.now())) throw new SecurityException();
            peer.lastSeen = System.currentTimeMillis();
            JsonNode data = json.readTree(message.getPayload());
            String type = data.path("type").asText();
            if (peer.room == null) {
                if (!type.equals("join")) throw new IllegalArgumentException();
                join(peer, data.path("page").asText());
                return;
            }
            Room room = peer.room;
            synchronized (room) {
                if (!room.members.containsKey(peer.id)) return;
                if (!room.draft.id().equals(data.path("id").asText())) throw new IllegalArgumentException();
                switch (type) {
                    case "cursor" -> cursor(room, peer, data.path("cursor"));
                    case "update" -> update(room, peer, data);
                    case "publish", "discard" -> {
                        if (room.draft.version() != data.path("version").asLong(-1)) {
                            error(peer, "다른 관리자가 수정했습니다. 최신 내용을 확인한 뒤 다시 시도하세요.", false);
                        } else if (type.equals("discard")) discard(room, peer);
                        else publish(room, peer, data);
                    }
                    default -> throw new IllegalArgumentException();
                }
            }
        } catch (SecurityException e) {
            peer.close(CloseStatus.POLICY_VIOLATION);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is4xxClientError()) {
                error(peer, "변경 내용을 적용할 수 없습니다. 크기와 형식을 확인해 주세요.", false);
            } else peer.close(CloseStatus.SERVER_ERROR);
        } catch (IllegalArgumentException e) {
            error(peer, "공동 편집 요청을 확인해 주세요.", false);
        } catch (Exception e) {
            // Client retries unacknowledged changes. Do not log text, credentials or image bytes.
            peer.close(CloseStatus.SERVER_ERROR);
        }
    }

    private void join(Peer peer, String page) throws IOException {
        if (page.length() > 500 || !PAGE.matcher(page).matches()) throw new IllegalArgumentException();
        while (peer.socket.isOpen()) {
            Room room = rooms.computeIfAbsent(page, Room::new);
            synchronized (room) {
                if (rooms.get(page) != room) continue;
                if (room.members.size() >= 16) {
                    error(peer, "이 문서의 동시 편집 인원이 가득 찼습니다.", false);
                    return;
                }
                try {
                    if (room.draft == null) {
                        var response = editor.read(page, null, null);
                        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
                            error(peer, "Git 원본을 열 수 없습니다. 다시 열어 주세요.", false);
                            return;
                        }
                        room.git = response.getBody();
                        var saved = store.load(page).orElse(null);
                        if (saved != null && !saved.draft().source().equals(room.git.source())) {
                            room.draft = saved.draft();
                            room.images = saved.images();
                        } else {
                            if (saved != null) store.remove(page);
                            WikiEditor.Merge initial = editor.merge(Map.of("source", room.git.source()));
                            room.draft = new Draft(UUID.randomUUID().toString(), room.git.blob(), 0,
                                    initial.state(), initial.source(), Map.of());
                        }
                    }
                    if (!peer.socket.isOpen()) return;
                    peer.room = room;
                    room.members.put(peer.id, peer);
                    Draft d = room.draft;
                    peer.send(frame(Map.of("type", "init", "self", peer.id, "id", d.id(),
                            "version", d.version(), "state", d.state(), "base", d.base(),
                            "git", room.git, "images", room.images, "authors", d.authors().values())));
                    presence(room);
                } finally {
                    if (room.members.isEmpty()) rooms.remove(page, room);
                }
                return;
            }
        }
    }

    private void presence(Room room) throws IOException {
        var people = room.members.values().stream().map(p -> Map.of(
                "session", p.id, "name", p.actor.name, "user", p.actor.id, "cursor", p.cursor)).toList();
        room.broadcast(frame(Map.of("type", "presence", "people", people)));
    }

    private void cursor(Room room, Peer peer, JsonNode cursor) throws IOException {
        if (cursor.toString().length() > 800 || !(cursor.isObject() || cursor.isNull())) return;
        peer.cursor = cursor;
        room.broadcast(frame(Map.of("type", "cursor", "session", peer.id, "cursor", cursor)));
    }

    private void update(Room room, Peer peer, JsonNode data) throws IOException {
        String delta = data.path("delta").asText("");
        if (delta.isEmpty() || delta.length() > 600000) throw new IllegalArgumentException();
        Map<String, String> added = data.has("images")
                ? json.convertValue(data.get("images"), new TypeReference<>() {}) : Map.of();
        if (added == null || !WikiEditor.validImages(added)) throw new IllegalArgumentException();
        Draft old = room.draft;
        var merged = editor.merge(Map.of("state", old.state(), "delta", delta));
        var images = new HashMap<>(room.images);
        for (var e : added.entrySet()) {
            String existing = images.putIfAbsent(e.getKey(), e.getValue());
            if (existing != null && !existing.equals(e.getValue())) throw new IllegalArgumentException();
        }
        images.keySet().removeIf(key -> !merged.source().contains(key));
        if (!WikiEditor.validImages(images) || images.values().stream().mapToInt(String::length).sum() > 950000) {
            error(peer, "사진 용량이 큽니다. 사진을 줄이거나 나누어 저장하세요.", false);
            return;
        }
        var authors = new LinkedHashMap<>(old.authors());
        if (!old.source().equals(merged.source())) authors.put(peer.actor.id, peer.actor.name);
        Draft next = new Draft(old.id(), old.base(), old.version() + 1, merged.state(), merged.source(), authors);
        if (next.source().equals(room.git.source())) {
            store.remove(room.page);
            next = new Draft(next.id(), room.git.blob(), next.version(), next.state(), next.source(), Map.of());
        } else {
            store.store(room.page, next, images, !images.equals(room.images));
        }
        room.images = images;
        room.draft = next;
        room.broadcast(frame(Map.of("type", "update", "version", next.version(), "session", peer.id,
                "seq", data.path("seq").asLong(), "delta", delta, "images", added, "authors", next.authors().values())));
    }

    private void publish(Room room, Peer peer, JsonNode data) throws IOException {
        var author = admin(peer.actor);
        String base = data.path("base").asText();
        String summary = data.path("summary").asText("");
        if (!base.equals(room.git.blob()) || summary.length() > 100 || room.draft.source().isBlank()) {
            error(peer, "Git 원본과 변경 내용을 확인해 주세요.", false);
            return;
        }
        var d = room.draft;
        var change = new WikiEditor.Change(room.page, base, d.source(), summary, room.images);
        var response = editor.save(change, author, d.authors());
        var doc = response.getBody();
        if (response.getStatusCode().value() == 409 && doc != null) {
            room.git = doc;
            room.broadcast(frame(Map.of("type", "conflict", "git", doc)));
            return;
        }
        if (!response.getStatusCode().is2xxSuccessful() || doc == null) {
            error(peer, doc != null && doc.message() != null ? doc.message() :
                    "Git에 저장하지 못했습니다. 공동 초안은 유지됩니다.", false);
            return;
        }
        store.remove(room.page);
        room.git = doc;
        room.draft = new Draft(d.id(), doc.blob(), d.version() + 1, d.state(), doc.source(), Map.of());
        room.images = Map.of();
        room.broadcast(frame(Map.of("type", "published", "git", doc, "session", peer.id,
                "version", room.draft.version(), "name", peer.actor.name)));
    }

    private void discard(Room room, Peer peer) throws IOException {
        admin(peer.actor);
        if (room.members.size() != 1 || room.draft.authors().keySet().stream().anyMatch(id -> id != peer.actor.id)) {
            error(peer, "다른 관리자가 참여한 초안은 삭제할 수 없습니다.", false);
            return;
        }
        store.remove(room.page);
        room.members.remove(peer.id);
        rooms.remove(room.page, room);
        peer.send(frame(Map.of("type", "discarded")));
        peer.close(CloseStatus.NORMAL);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws IOException {
        Peer peer = sockets.remove(session.getId());
        if (peer == null || peer.room == null) return;
        Room room = peer.room;
        synchronized (room) {
            room.members.remove(peer.id);
            if (room.members.isEmpty()) rooms.remove(room.page, room);
            else presence(room);
        }
    }
}
