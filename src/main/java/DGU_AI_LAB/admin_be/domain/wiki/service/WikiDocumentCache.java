package DGU_AI_LAB.admin_be.domain.wiki.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

/** 편집기 저장이 성공한 직후, 같은 문서를 보는 각 탭에서 다시 git fetch 하는 일을 피한다. */
final class WikiDocumentCache {
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final int MAX_PAGES = 64;
    private static final int MAX_BASES = 16;
    private record Saved(WikiEditor.Document doc, Set<String> bases, Instant expires, long bytes) {}

    private final LinkedHashMap<String, Saved> pages = new LinkedHashMap<>();
    private final Clock clock;
    private final long capacity;
    private long used;

    WikiDocumentCache(Clock clock, long capacity) {
        this.clock = clock;
        this.capacity = capacity;
    }

    void remember(String page, String base, WikiEditor.Document document) {
        Instant now = clock.instant();
        evictExpired(now);
        Saved previous = pages.remove(page);
        if (previous != null) used -= previous.bytes;
        if (document.blob() == null || document.source() == null || document.html() == null) return;
        long bytes = 2L * (document.source().length() + (long) document.html().length());
        if (document.images() != null) {
            for (var entry : document.images().entrySet()) {
                bytes += 2L * (entry.getKey().length() + (long) entry.getValue().length());
            }
        }
        if (bytes > capacity) return;
        // 편집 외부에서 다른 커밋이 들어왔거나 새로 불러온 화면이 더 최신이면 잘못 덮어쓰지 않는다.
        var bases = new LinkedHashSet<String>();
        if (previous != null && previous.doc.blob().equals(base)) bases.addAll(previous.bases);
        bases.add(base);
        if (bases.size() > MAX_BASES) bases.remove(bases.iterator().next());
        pages.put(page, new Saved(document, bases, now.plus(TTL), bytes));
        used += bytes;
        while (pages.size() > MAX_PAGES || used > capacity) {
            used -= pages.remove(pages.keySet().iterator().next()).bytes;
        }
    }

    WikiEditor.Document find(String page, String base, String version) {
        evictExpired(clock.instant());
        Saved saved = pages.get(page);
        if (saved == null || !saved.doc.blob().equals(version) || !saved.bases.contains(base)) return null;
        return saved.doc;
    }

    private void evictExpired(Instant now) {
        var iterator = pages.values().iterator();
        while (iterator.hasNext()) {
            Saved oldest = iterator.next();
            if (oldest.expires.isAfter(now)) break;
            used -= oldest.bytes;
            iterator.remove();
        }
    }
}
