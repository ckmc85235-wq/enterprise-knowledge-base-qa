-- 补齐高频查询缺失的索引。
-- MySQL 8.0 不支持 ADD INDEX IF NOT EXISTS，这里用 information_schema 判重 + 动态 SQL 保证可重复执行。

SET @exists := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'kb_chunk' AND index_name = 'idx_doc_chunk');
SET @sql := IF(@exists = 0,
    'ALTER TABLE kb_chunk ADD INDEX idx_doc_chunk (document_id, chunk_index)',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'kb_chat_session' AND index_name = 'idx_user_time');
SET @sql := IF(@exists = 0,
    'ALTER TABLE kb_chat_session ADD INDEX idx_user_time (user_id, update_time)',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'kb_audit_log' AND index_name = 'idx_action_time');
SET @sql := IF(@exists = 0,
    'ALTER TABLE kb_audit_log ADD INDEX idx_action_time (action, create_time)',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @exists := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'kb_join_request' AND index_name = 'idx_kb_status');
SET @sql := IF(@exists = 0,
    'ALTER TABLE kb_join_request ADD INDEX idx_kb_status (kb_id, status)',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
