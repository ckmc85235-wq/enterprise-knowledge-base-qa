ALTER TABLE kb_document
    ADD COLUMN content_hash CHAR(64) DEFAULT NULL,
    ADD INDEX idx_kb_hash (kb_id, content_hash);

CREATE TABLE IF NOT EXISTS kb_parse_log (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    document_id    BIGINT        NOT NULL,
    kb_id          BIGINT        NOT NULL,
    status         VARCHAR(16)   NOT NULL,
    download_ms    BIGINT        NOT NULL DEFAULT 0,
    parse_ms       BIGINT        NOT NULL DEFAULT 0,
    chunk_ms       BIGINT        NOT NULL DEFAULT 0,
    embed_ms       BIGINT        NOT NULL DEFAULT 0,
    store_db_ms    BIGINT        NOT NULL DEFAULT 0,
    store_index_ms BIGINT        NOT NULL DEFAULT 0,
    total_ms       BIGINT        NOT NULL DEFAULT 0,
    chunk_count    INT           NOT NULL DEFAULT 0,
    error_message  VARCHAR(1024) DEFAULT NULL,
    create_time    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_document (document_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='解析日志';
