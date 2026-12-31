package DGU_AI_LAB.admin_be.domain.wiki.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;
import java.util.Optional;

/** One checkpoint per page. Cursors and login credentials are never persisted. */
@Component
@RequiredArgsConstructor
class WikiDraftStore {
    record Draft(String id, String base, long version, String state, String source, Map<Long, String> authors) {}
    record Saved(Draft draft, Map<String, String> images) {}

    private final JdbcTemplate database;
    private final ObjectMapper json;

    Optional<Saved> load(String page) {
        return database.query("SELECT checkpoint, images FROM wiki_drafts WHERE page_path = ?", rows -> {
            if (!rows.next()) return Optional.empty();
            try {
                return Optional.of(new Saved(json.readValue(rows.getBytes(1), Draft.class),
                        json.readValue(rows.getBytes(2), new TypeReference<>() {})));
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read wiki draft", e);
            }
        }, page);
    }

    void store(String page, Draft draft, Map<String, String> photos, boolean updateImages) throws IOException {
        byte[] snapshot = json.writeValueAsBytes(draft);
        if (!updateImages && database.update(
                "UPDATE wiki_drafts SET checkpoint = ?, updated_at = CURRENT_TIMESTAMP(6) WHERE page_path = ?",
                snapshot, page) == 1) return;
        byte[] images = json.writeValueAsBytes(photos);
        database.update("""
                INSERT INTO wiki_drafts (page_path, checkpoint, images, updated_at)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP(6))
                ON DUPLICATE KEY UPDATE checkpoint = ?, images = ?, updated_at = CURRENT_TIMESTAMP(6)
                """, page, snapshot, images, snapshot, images);
    }

    void remove(String page) {
        database.update("DELETE FROM wiki_drafts WHERE page_path = ?", page);
    }
}
