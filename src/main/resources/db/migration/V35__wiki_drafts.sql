-- 관리자용 미게시 공동 초안. 문서가 게시되거나 초안을 삭제하면 행도 제거한다.
CREATE TABLE wiki_drafts (
    page_path VARCHAR(500) COLLATE utf8mb4_bin NOT NULL PRIMARY KEY,
    checkpoint MEDIUMBLOB NOT NULL,
    images MEDIUMBLOB NOT NULL,
    updated_at DATETIME(6) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
