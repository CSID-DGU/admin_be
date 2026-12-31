package DGU_AI_LAB.admin_be.domain.wiki;

import DGU_AI_LAB.admin_be.domain.users.entity.Role;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiLiveUpdates;
import DGU_AI_LAB.admin_be.domain.wiki.service.WikiEditor;
import DGU_AI_LAB.admin_be.domain.users.entity.User;
import DGU_AI_LAB.admin_be.domain.users.repository.UserRepository;
import DGU_AI_LAB.admin_be.global.auth.jwt.JwtProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class WikiCommentTest {
    private static final String API = "/api/admin/wiki/comments";
    private static final String PAGE = "infra/operations/운영-매뉴얼.md";
    private static final Map<String, Object> ANCHOR = Map.of(
            "quote", "신청 번호", "before", "먼저 ", "after", "를 확인한다.", "count", 2);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtProvider jwt;
    @Autowired JdbcTemplate db;
    @Autowired WikiLiveUpdates live;
    private User first;
    private User second;

    @BeforeEach
    void setup() {
        first = account(1, "관리자", Role.ADMIN);
        second = account(2, "다른 관리자", Role.ADMIN);
    }

    @AfterEach
    void cleanup() {
        db.update("delete from wiki_comments where parent_id is not null");
        db.update("delete from wiki_comments");
        users.deleteAll();
    }

    @Test
    void adminOnlyAndRevocation() throws Exception {
        mvc.perform(get(API).param("page", PAGE)).andExpect(status().isUnauthorized());
        call(account(3, "일반", Role.USER), get(API).param("page", PAGE), null, 403);
        call(account(4, "LAB", Role.LAB_ADMIN), post(API), createRequest(), 403);
        String token = jwt.getIssueToken(first.getUserId(), true);
        first.changeRole(Role.USER);
        users.save(first);
        mvc.perform(get(API).param("page", PAGE).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void stampsAuthenticatedAuthorAndKeepsOtherPeoplesReplies() throws Exception {
        long id = call(first, post(API), createRequest(), 201).asLong();
        long reply = call(second, post(API + "/" + id + "/replies"), Map.of("content", "답글"), 201).asLong();
        JsonNode list = list(first);
        assertThat(list.path("viewerName").asText()).isEqualTo("관리자");
        JsonNode items = list.path("comments");
        assertThat(items.size()).isEqualTo(2);
        assertThat(items.get(0).path("authorName").asText()).isEqualTo("관리자");
        assertThat(items.get(0).path("mine").asBoolean()).isTrue();
        assertThat(items.get(0).path("anchor").path("quote").asText()).isEqualTo("신청 번호");
        assertThat(items.get(1).path("mine").asBoolean()).isFalse();
        assertThat(items.get(1).path("parentId").asLong()).isEqualTo(id);
        assertThat(items.get(1).path("authorName").asText()).isEqualTo("다른 관리자");
        assertThat(items.toString()).doesNotContain("@", "studentId", "authorId");
        assertThat(call(first, get(API).param("page", "index.md"), null, 200).path("comments").size()).isZero();
        call(first, post(API + "/" + reply + "/replies"), Map.of("content","추가"), 400);
        call(second, patch(API + "/" + id), Map.of("content","변경","version",0), 403);
        call(first, delete(API + "/" + reply + "?version=0"), null, 403);
        call(first, delete(API + "/" + id + "?version=0"), null, 204);
        assertThat(list(first).at("/comments/0/content").isNull()).isTrue();
        assertThat(list(first).at("/comments/1/content").asText()).isEqualTo("답글");
        call(second, delete(API + "/" + reply + "?version=0"), null, 204);
        assertThat(list(first).path("comments").size()).isZero();
    }

    @Test
    void changesRequireCurrentVersionAndOnlyRootCanBeResolved() throws Exception {
        long id = call(first, post(API), createRequest(), 201).asLong();
        String path = API + "/" + id;
        call(first, patch(path), Map.of("content", "수정 내용", "version", 0), 204);
        call(first, patch(path), Map.of("content", "이전 창에서 수정", "version", 0), 409);
        call(first, delete(path + "?version=0"), null, 409);
        assertThat(list(first).at("/comments/0/content").asText()).isEqualTo("수정 내용");
        call(second, put(path + "/resolution"), Map.of("resolved", true, "version", 1), 204);
        assertThat(list(first).at("/comments/0/resolvedBy").asText()).isEqualTo("다른 관리자");
        call(first, post(path + "/replies"), Map.of("content", "답글"), 409);
        call(first, put(path + "/resolution"), Map.of("resolved", false, "version", 2), 204);
        var move = Map.of("anchor", Map.of("quote","새 문장","before","","after","","count",1), "version",3);
        call(second, put(path + "/anchor"), move, 403);
        call(first, put(path + "/anchor"), move, 204);
        assertThat(list(first).at("/comments/0/anchor/quote").asText()).isEqualTo("새 문장");
        long reply = call(second, post(path + "/replies"), Map.of("content", "답글"), 201).asLong();
        call(first, put(API + "/" + reply + "/resolution"), Map.of("resolved", true, "version", 0), 400);
        call(second, patch(API + "/" + reply), Map.of("content","수정한 답글","version",0), 204);
        assertThat(list(first).at("/comments/1/content").asText()).isEqualTo("수정한 답글");
    }

    @Test
    void validatesPageTextAndAnchor() throws Exception {
        call(first, get(API).param("page", "../wrong.md"), null, 400);
        call(first, post(API), Map.of("page", PAGE, "content", " ", "anchor", ANCHOR), 400);
        call(first, post(API), Map.of("page", PAGE, "content", "글자".repeat(1501), "anchor", ANCHOR), 400);
        call(first, post(API), Map.of("page", PAGE, "content", "내용", "anchor", Map.of()), 400);
        call(first, post(API + "/999999/replies"), Map.of("content", "답글"), 404);
        assertThat(list(first).path("comments").size()).isZero();
    }

    @Test
    void changesWakeOnlyReadersOfThatDocumentAfterCommit() throws Exception {
        var current = (WikiLiveUpdates.Version) live.watch(PAGE, "").getResult();
        var other = live.watch("other.md", ((WikiLiveUpdates.Version) live.watch("other.md", "").getResult()).cursor());
        var pending = mvc.perform(get("/api/admin/wiki/live")
                .param("page", PAGE).param("since", current.cursor())
                .header("Authorization", "Bearer " + jwt.getIssueToken(second.getUserId(), true)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted())
                .andReturn();
        call(first, post(API), createRequest(), 201);
        var event = (WikiLiveUpdates.Version) pending.getAsyncResult(2000);
        assertThat(event.cursor()).isNotEqualTo(current.cursor());
        assertThat(other.hasResult()).isFalse();
        mvc.perform(asyncDispatch(pending)).andExpect(status().isOk());
        assertThat(live.watch(PAGE, current.cursor()).getResult()).isEqualTo(event);
        var awaiting = live.watch(PAGE, event.cursor());
        assertThat(event.comments()).isNotEqualTo(current.comments());
        var doc = new WikiEditor.Document(PAGE, "new-blob", "내용", "<p>내용</p>", "sha", null, null);
        live.documentChanged(PAGE, "base", doc);
        var update = (WikiLiveUpdates.Version) awaiting.getResult();
        assertThat(update.document()).isEqualTo("new-blob");
        assertThat(update.comments()).isEqualTo(event.comments());
        assertThat(live.saved(PAGE, "base", update.document())).isEqualTo(doc);
        live.commentsChanged(PAGE);
        var comment = (WikiLiveUpdates.Version) live.watch(PAGE, update.cursor()).getResult();
        assertThat(comment.document()).isEqualTo("new-blob");
        assertThat(comment.comments()).isNotEqualTo(update.comments());
    }

    @Test
    void revokedReaderCannotFinishLiveRequest() throws Exception {
        var current = (WikiLiveUpdates.Version) live.watch(PAGE, "").getResult();
        var pending = mvc.perform(get("/api/admin/wiki/live")
                .param("page", PAGE).param("since", current.cursor())
                .header("Authorization", "Bearer " + jwt.getIssueToken(second.getUserId(), true)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted())
                .andReturn();
        second.changeRole(Role.USER);
        users.save(second);
        live.commentsChanged(PAGE);
        pending.getAsyncResult(2000);
        mvc.perform(asyncDispatch(pending)).andExpect(status().isForbidden());
    }

    @Test
    void documentEndpointsRequireAdminAndStayOffWithoutAnEditor() throws Exception {
        String docs = "/api/admin/wiki/document";
        User user = account(3, "사용자", Role.LAB_ADMIN);
        call(user, get("/api/admin/wiki/live").param("page", PAGE), null, 403);
        call(user, get(docs).param("page", PAGE), null, 403);
        call(user, put(docs), Map.of(), 403);
        call(first, put(docs), Map.of("page","../wrong.md","base","0".repeat(40),"source","test"), 400);
        call(first, get(docs).param("page", PAGE), null, 503);
    }

    @Test
    void gitHubGistIsPrivateAndRequiresTheInitiatingAdmin() throws Exception {
        String github = "/api/admin/wiki/github";
        mvc.perform(get(github)).andExpect(status().isUnauthorized());
        call(account(3, "일반", Role.USER), get(github), null, 403);
        call(account(4, "LAB", Role.LAB_ADMIN), post(github + "/attempts"), null, 403);
        assertThat(call(first, get(github), null, 200).path("enabled").asBoolean()).isTrue();
        var flow = call(first, post(github + "/attempts"), Map.of("githubId", 5, "login", "spoof"), 201);
        assertThat(flow.path("userCode").asText()).startsWith("provi-wiki-");
        String url = github + "/attempts/" + flow.path("attempt").asText();
        call(second, post(url + "/verify"), Map.of("url","https://example.invalid"), 410);
        call(first, post(url + "/verify"), Map.of(), 400);
        call(first, post(url + "/verify"), Map.of("url","https://example.invalid"), 400);
        call(first, post(url + "/confirm"), Map.of("githubId", 5, "userId", second.getUserId()), 410);
        call(first, delete(url), null, 204);
        call(first, post(url + "/verify"), Map.of("url","https://example.invalid"), 410);
        call(first, delete(github), null, 204);
    }

    private Map<String,Object> createRequest() {
        return Map.of("page", PAGE, "anchor", ANCHOR, "content", "첫 댓글",
                "authorId", second.getUserId(), "authorName", "다른 관리자");
    }

    private JsonNode list(User user) throws Exception {
        return call(user, get(API).param("page",PAGE), null, 200);
    }

    private JsonNode call(User user, MockHttpServletRequestBuilder request, Object body, int expected) throws Exception {
        request.header("Authorization", "Bearer " + jwt.getIssueToken(user.getUserId(), true));
        if (body != null) request.contentType(APPLICATION_JSON).content(json.writeValueAsBytes(body));
        byte[] bytes = mvc.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(bytes).path("data");
    }

    private User account(int id, String name, Role role) {
        User user = User.builder().email("wiki" + id + "@example.test").name(name).studentId("202600000" + id)
                .phone("010-0000-000" + id).password("test").department("test").build();
        user.changeRole(role);
        return users.save(user);
    }
}
