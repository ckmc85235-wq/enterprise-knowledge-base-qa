-- 刷新令牌表：访问令牌短有效期（2h），刷新令牌长有效期（7d）且一次性使用（轮换）
-- 只存 SHA-256 哈希，不存明文；已使用/吊销的令牌立即失效

CREATE TABLE IF NOT EXISTS kb_refresh_token (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT      NOT NULL COMMENT '所属用户',
    token_hash  VARCHAR(64) NOT NULL COMMENT 'SHA-256(token)，不存明文',
    expires_at  DATETIME    NOT NULL COMMENT '过期时间',
    revoked     TINYINT     NOT NULL DEFAULT 0 COMMENT '0=有效 1=已吊销/已轮换',
    create_time DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_token_hash (token_hash),
    INDEX idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='刷新令牌';