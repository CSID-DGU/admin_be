package DGU_AI_LAB.admin_be.domain.wiki.service;

import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments.*;
import DGU_AI_LAB.admin_be.domain.wiki.entity.WikiComment;
import DGU_AI_LAB.admin_be.domain.wiki.repository.WikiCommentRepository;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import DGU_AI_LAB.admin_be.global.util.AfterCommit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(isolation = Isolation.READ_COMMITTED)
public class WikiCommentService {
    private final WikiCommentRepository repository;
    private final WikiLiveUpdates live;

    private void changed(WikiComment comment) {
        String path = comment.getPagePath();
        AfterCommit.run("위키 댓글 변경", () -> live.commentsChanged(path));
    }

    @Transactional(readOnly = true)
    public Page list(String page, CustomUserDetails viewer) {
        return new Page(viewer.getName(), repository.findByPagePathOrderById(page).stream()
                .map(comment -> comment.toItem(viewer.getUserId())).toList());
    }

    public Long create(Create request, CustomUserDetails actor) {
        WikiComment comment = repository.save(new WikiComment(request.page(), request.anchor(), request.content(), actor));
        changed(comment);
        return comment.getId();
    }

    public Long reply(Long id, Reply request, CustomUserDetails actor) {
        WikiComment reply = repository.save(lock(id).reply(request.content(), actor));
        changed(reply);
        return reply.getId();
    }

    public void edit(Long id, Edit request, CustomUserDetails actor) {
        WikiComment comment = lock(id);
        comment.requireAuthor(actor.getUserId());
        comment.checkVersion(request.version());
        comment.edit(request.content());
        changed(comment);
    }

    public void resolve(Long id, Resolution request, CustomUserDetails actor) {
        WikiComment comment = lock(id);
        comment.checkVersion(request.version());
        comment.resolve(request.resolved() ? actor.getName() : null);
        changed(comment);
    }

    public void reattach(Long id, Reattach request, CustomUserDetails actor) {
        WikiComment comment = lock(id);
        comment.requireAuthor(actor.getUserId());
        comment.checkVersion(request.version());
        comment.setAnchor(request.anchor());
        changed(comment);
    }

    public void delete(Long id, long version, CustomUserDetails actor) {
        // 원댓글을 먼저 잠가 답글 등록과 삭제가 동시에 실행되어도 다른 사람의 답글을 지우지 않는다.
        Long rootId = repository.findRootId(id).orElseThrow(WikiCommentService::missing);
        WikiComment root = lock(rootId);
        WikiComment target = rootId.equals(id) ? root : lock(id);
        target.requireAuthor(actor.getUserId());
        target.checkVersion(version);
        changed(root);
        if (target == root && repository.existsByParentId(id)) {
            root.removeContent();
            return;
        }
        repository.delete(target);
        if (target != root && root.deleted() && !repository.existsByParentId(rootId)) {
            repository.delete(root);
        }
    }

    private WikiComment lock(Long id) {
        return repository.lockById(id).orElseThrow(WikiCommentService::missing);
    }

    private static BusinessException missing() {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
    }
}
