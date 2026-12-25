-- ============================================================
-- V1__init.sql - Knowledge Assistant initial schema
-- Flyway versioned migration
-- ============================================================

-- ------------------------------------------------------------
-- 用户表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS sys_user (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    username    VARCHAR(64)  NOT NULL UNIQUE COMMENT '登录名',
    password    VARCHAR(256) NOT NULL COMMENT 'BCrypt 哈希',
    real_name   VARCHAR(64)  DEFAULT NULL COMMENT '姓名',
    email       VARCHAR(128) DEFAULT NULL COMMENT '邮箱',
    phone       VARCHAR(32)  DEFAULT NULL COMMENT '手机号',
    avatar      VARCHAR(512) DEFAULT NULL COMMENT '头像URL',
    role        VARCHAR(32)  NOT NULL DEFAULT 'USER' COMMENT '角色: USER / KB_ADMIN / ADMIN',
    deleted     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_role (role),
    INDEX idx_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户';

-- ------------------------------------------------------------
-- 知识库
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS kb_knowledge_base (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(128) NOT NULL COMMENT '知识库名称',
    description VARCHAR(512) DEFAULT NULL COMMENT '简介',
    owner_id    BIGINT       NOT NULL COMMENT '所有者ID',
    icon        VARCHAR(512) DEFAULT NULL COMMENT '图标',
    visibility  VARCHAR(16)  NOT NULL DEFAULT 'PRIVATE' COMMENT 'PRIVATE / PUBLIC',
    deleted     TINYINT      NOT NULL DEFAULT 0,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_owner (owner_id),
    INDEX idx_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库';

-- ------------------------------------------------------------
-- 知识库成员
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS kb_member (
    id       BIGINT AUTO_INCREMENT PRIMARY KEY,
    kb_id    BIGINT      NOT NULL,
    user_id  BIGINT      NOT NULL,
    role     VARCHAR(32) NOT NULL DEFAULT 'VIEWER' COMMENT 'VIEWER / KB_ADMIN',
    UNIQUE KEY uk_kb_user (kb_id, user_id),
    INDEX idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库成员';

-- ------------------------------------------------------------
-- 文档
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS kb_document (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    kb_id          BIGINT       NOT NULL COMMENT '知识库ID',
    title          VARCHAR(256) NOT NULL COMMENT '文档标题',
    file_name      VARCHAR(512) DEFAULT NULL COMMENT '原始文件名',
    object_name    VARCHAR(512) DEFAULT NULL COMMENT 'MinIO object',
    file_size      BIGINT       DEFAULT 0,
    file_type      VARCHAR(16)  DEFAULT NULL COMMENT '扩展名 .pdf/.docx 等',
    uploader_id    BIGINT       NOT NULL,
    parse_status   VARCHAR(16)  NOT NULL DEFAULT 'UPLOADED' COMMENT 'UPLOADED/PARSING/PARSED/FAILED',
    parse_error    TEXT         DEFAULT NULL,
    chunk_count    INT          DEFAULT 0 COMMENT '分块数量',
    deleted        TINYINT      NOT NULL DEFAULT 0,
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_kb (kb_id),
    INDEX idx_status (parse_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='文档';

-- ------------------------------------------------------------
-- 会话
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS kb_chat_session (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    kb_id       BIGINT       NOT NULL,
    title       VARCHAR(256) DEFAULT NULL,
    deleted     TINYINT      NOT NULL DEFAULT 0,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user (user_id),
    INDEX idx_kb (kb_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会话';

-- ------------------------------------------------------------
-- 消息
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS kb_chat_message (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id  BIGINT   NOT NULL,
    role        VARCHAR(16) NOT NULL COMMENT 'USER / ASSISTANT',
    content     MEDIUMTEXT   DEFAULT NULL,
    refs        TEXT         DEFAULT NULL COMMENT '引用 JSON',
    feedback    VARCHAR(16)  DEFAULT NULL COMMENT 'LIKE / DISLIKE / NULL',
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_session (session_id),
    INDEX idx_create (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='聊天消息';

-- ============================================================
-- 初始化管理员账号（用户名 admin，初始口令 ChangeMe_2026!，首次登录后立即修改）
-- ============================================================
INSERT IGNORE INTO sys_user (username, password, real_name, role) VALUES
('admin', '$2a$10$XnF5tUTksl6nYy4qKtle0OGPGR23x.gEkpK4nnllI3acj5hXnlSZ2', '系统管理员', 'ADMIN');
