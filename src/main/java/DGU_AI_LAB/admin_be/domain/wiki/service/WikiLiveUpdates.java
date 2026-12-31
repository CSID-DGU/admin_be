package DGU_AI_LAB.admin_be.domain.wiki.service;

import org.springframework.stereotype.Service;
import org.springframework.web.context.request.async.DeferredResult;

import java.time.Clock;
import java.util.*;

/**
 * 단일 Admin BE의 문서별 변경 알림. 긴 폴링 요청은 서블릿 스레드와 DB 연결을 점유하지 않는다.
 * 변경 번호만 알려 주고 실제 원문과 댓글은 새 요청에서 권한을 다시 확인한 뒤 돌려준다.
 */
@Service
public class WikiLiveUpdates {
    public record Version(String cursor, String document, String comments) {}

    // 캐시는 이 서비스의 잠금 안에서만 사용한다. 원문과 렌더링 결과, 사진을 합쳐 최대 8 MiB.
    private final WikiDocumentCache documents = new WikiDocumentCache(Clock.systemUTC(), 8L * 1024 * 1024);

    private final Version initial = new Version(UUID.randomUUID().toString(), null, UUID.randomUUID().toString());
    private final Map<String, Version> versions = new LinkedHashMap<>();
    private final Map<String, Set<DeferredResult<Version>>> waiting = new HashMap<>();

    public synchronized DeferredResult<Version> watch(String page, String since) {
        Version current = versions.getOrDefault(page, initial);
        DeferredResult<Version> result = new DeferredResult<>(22_000L, current);
        if (!current.cursor().equals(since)) {
            result.setResult(current);
        } else {
            waiting.computeIfAbsent(page, key -> new HashSet<>()).add(result);
            result.onCompletion(() -> remove(page, result));
        }
        return result;
    }

    private synchronized void remove(String page, DeferredResult<Version> result) {
        Set<DeferredResult<Version>> subscribers = waiting.get(page);
        if (subscribers != null && subscribers.remove(result) && subscribers.isEmpty()) waiting.remove(page);
    }

    public void commentsChanged(String page) {
        publish(page, null, null);
    }

    public void documentChanged(String page, String base, WikiEditor.Document document) {
        publish(page, base, document);
    }

    public synchronized WikiEditor.Document saved(String page, String base, String version) {
        return documents.find(page, base, version);
    }

    private void publish(String page, String base, WikiEditor.Document saved) {
        Version version;
        Set<DeferredResult<Version>> subscribers;
        synchronized (this) {
            Version previous = versions.getOrDefault(page, initial);
            String cursor = UUID.randomUUID().toString();
            if (saved != null) {
                documents.remember(page, base, saved);
                version = new Version(cursor, saved.blob(), previous.comments());
            } else {
                version = new Version(cursor, previous.document(), cursor);
            }
            versions.remove(page);
            versions.put(page, version);
            if (versions.size() > 1024) versions.remove(versions.keySet().iterator().next());
            subscribers = waiting.remove(page);
        }
        if (subscribers != null) subscribers.forEach(result -> result.setResult(version));
    }
}
