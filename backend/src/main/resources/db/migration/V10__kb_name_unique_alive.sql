-- V8 的 uk_owner_name(owner_id, name, deleted) 与软删除冲突：
-- deleted 只有 0/1，同一 owner 下同名库被软删两次会出现两行 (owner, name, 1)，第二次删除撞唯一键。
-- 改为对"存活行"建唯一索引：deleted=0 时取 name，已删行取 NULL，MySQL 唯一索引允许多个 NULL。

ALTER TABLE kb_knowledge_base DROP INDEX uk_owner_name;

ALTER TABLE kb_knowledge_base
    ADD COLUMN name_alive VARCHAR(128)
        GENERATED ALWAYS AS (IF(deleted = 0, name, NULL)) VIRTUAL COMMENT '仅存活行取 name，供唯一索引使用',
    ADD UNIQUE KEY uk_owner_name (owner_id, name_alive);
