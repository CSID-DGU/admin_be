-- GitHub의 영구 ID를 기준으로 한 계정만 연결한다. OAuth 토큰과 개인 이메일은 저장하지 않는다.
CREATE TABLE wiki_github_links (
    user_id BIGINT NOT NULL PRIMARY KEY,
    github_id BIGINT NOT NULL UNIQUE,
    login VARCHAR(39) NOT NULL,
    linked_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL,
    CONSTRAINT fk_wiki_github_user FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
