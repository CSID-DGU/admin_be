package DGU_AI_LAB.admin_be.domain.wiki.entity;

import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments.Anchor;
import DGU_AI_LAB.admin_be.domain.wiki.dto.WikiComments.Item;
import DGU_AI_LAB.admin_be.error.ErrorCode;
import DGU_AI_LAB.admin_be.error.exception.BusinessException;
import DGU_AI_LAB.admin_be.global.auth.CustomUserDetails;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "wiki_comments", indexes = @Index(name = "idx_wiki_comments_page", columnList = "page_path,id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WikiComment {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    @Getter
    @Column(name = "page_path", nullable = false, length = 500)
    private String pagePath;
    @Getter
    @Column(name = "parent_id")
    private Long parentId;
    @Column(nullable = false)
    private Long authorId;
    @Column(nullable = false, length = 100)
    private String authorName;
    @Column(length = 3000)
    private String content;
    @Column(length = 1500)
    private String quoteText;
    @Column(length = 64)
    private String contextBefore;
    @Column(length = 64)
    private String contextAfter;
    private Integer matchCount;
    @Column(nullable = false)
    private LocalDateTime createdAt;
    private LocalDateTime editedAt;
    @Column(length = 100)
    private String resolvedBy;
    @Version
    private long version;

    public WikiComment(String page, Anchor anchor, String content, CustomUserDetails author) {
        this.pagePath = page;
        this.authorId = author.getUserId();
        this.authorName = author.getName();
        this.content = content.strip();
        this.createdAt = LocalDateTime.now();
        if (anchor != null) setAnchor(anchor);
    }

    public WikiComment reply(String text, CustomUserDetails author) {
        requireRoot();
        if (resolvedBy != null) throw new BusinessException(ErrorCode.WIKI_COMMENT_CONFLICT);
        WikiComment reply = new WikiComment(pagePath, null, text, author);
        reply.parentId = id;
        return reply;
    }

    public void requireRoot() {
        if (parentId != null) throw new BusinessException(ErrorCode.INVALID_INPUT_VALUE);
    }

    public void checkVersion(long expected) {
        if (version != expected) throw new BusinessException(ErrorCode.WIKI_COMMENT_CONFLICT);
    }

    public void requireAuthor(Long userId) {
        if (deleted()) throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND);
        if (!authorId.equals(userId)) throw new BusinessException(ErrorCode.ACCESS_DENIED);
    }

    public boolean deleted() {
        return content == null;
    }

    public void removeContent() {
        content = null;
        editedAt = null;
    }

    public void edit(String text) {
        content = text.strip();
        editedAt = LocalDateTime.now();
    }

    public void resolve(String name) {
        requireRoot();
        resolvedBy = name;
    }

    public void setAnchor(Anchor anchor) {
        requireRoot();
        quoteText = anchor.quote();
        contextBefore = anchor.before();
        contextAfter = anchor.after();
        matchCount = anchor.count();
    }

    public Item toItem(Long viewer) {
        Anchor anchor = parentId == null ? new Anchor(quoteText, contextBefore, contextAfter, matchCount) : null;
        return new Item(id, parentId, deleted() ? null : authorName, !deleted() && authorId.equals(viewer),
                content, createdAt, editedAt, anchor, resolvedBy, version);
    }
}
