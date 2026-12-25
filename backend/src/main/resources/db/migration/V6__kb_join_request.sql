CREATE TABLE IF NOT EXISTS kb_join_request (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    kb_id       BIGINT      NOT NULL,
    user_id     BIGINT      NOT NULL,
    reason      VARCHAR(255) DEFAULT NULL,
    status      VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / APPROVED / REJECTED',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    review_time DATETIME    DEFAULT NULL,
    reviewer_id BIGINT      DEFAULT NULL,
    UNIQUE KEY uk_kb_user (kb_id, user_id),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库加入申请';
