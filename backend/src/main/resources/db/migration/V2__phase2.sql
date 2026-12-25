-- 分块元数据。向量不落 MySQL，由 Lucene KnnFloatVectorField 保存。
CREATE TABLE IF NOT EXISTS kb_chunk (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    kb_id        BIGINT       NOT NULL,
    document_id  BIGINT       NOT NULL,
    chunk_index  INT          NOT NULL,
    content      MEDIUMTEXT   NOT NULL,
    heading      VARCHAR(512) DEFAULT NULL,
    page_no      INT          DEFAULT NULL,
    char_count   INT          NOT NULL DEFAULT 0,
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_document (document_id),
    INDEX idx_kb (kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档分块';

CREATE TABLE IF NOT EXISTS kb_model_config (
    id               BIGINT PRIMARY KEY,
    chat_model       VARCHAR(128) NOT NULL DEFAULT 'deepseek-chat',
    embedding_model  VARCHAR(128) NOT NULL DEFAULT 'BAAI/bge-m3',
    rerank_model     VARCHAR(128) NOT NULL DEFAULT 'BAAI/bge-reranker-v2-m3',
    chunk_size       INT          NOT NULL DEFAULT 500,
    chunk_overlap    INT          NOT NULL DEFAULT 80,
    retrieve_top_k   INT          NOT NULL DEFAULT 20,
    rrf_k            INT          NOT NULL DEFAULT 60,
    rerank_top_n     INT          NOT NULL DEFAULT 10,
    prompt_top_n     INT          NOT NULL DEFAULT 5,
    enable_rerank    TINYINT      NOT NULL DEFAULT 1,
    enable_rewrite   TINYINT      NOT NULL DEFAULT 1,
    rate_limit_per_min INT        NOT NULL DEFAULT 30,
    update_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模型与检索参数';

INSERT IGNORE INTO kb_model_config (id) VALUES (1);

CREATE TABLE IF NOT EXISTS kb_audit_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       DEFAULT NULL,
    action      VARCHAR(64)  NOT NULL,
    target      VARCHAR(128) DEFAULT NULL,
    detail      VARCHAR(1024) DEFAULT NULL,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_action (action),
    INDEX idx_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='操作日志';
