-- 원댓글과 답글을 함께 보관한다. 이름은 작성 당시의 값이고 권한 비교에는 사용자 번호를 쓴다.
CREATE TABLE wiki_comments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    page_path VARCHAR(500) COLLATE utf8mb4_bin NOT NULL,
    parent_id BIGINT NULL,
    author_id BIGINT NOT NULL,
    author_name VARCHAR(100) NOT NULL,
    content VARCHAR(3000) NULL,
    quote_text VARCHAR(1500) NULL,
    context_before VARCHAR(64) NULL,
    context_after VARCHAR(64) NULL,
    match_count INT NULL,
    created_at DATETIME(6) NOT NULL,
    edited_at DATETIME(6) NULL,
    resolved_by VARCHAR(100) NULL,
    version BIGINT NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_wiki_comments_page (page_path, id),
    CONSTRAINT fk_wiki_comments_parent FOREIGN KEY (parent_id) REFERENCES wiki_comments(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
