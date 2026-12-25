-- 同一 owner 下知识库名唯一（不同用户可同名）
-- 前置：先清理历史重名数据，只保留 id 最小的一条（其余加后缀区分），否则唯一索引创建会失败

UPDATE kb_knowledge_base k
JOIN (
    SELECT id, owner_id, name,
           ROW_NUMBER() OVER (PARTITION BY owner_id, name, deleted ORDER BY id) AS rn
    FROM kb_knowledge_base
) d ON d.id = k.id
SET k.name = CONCAT(k.name, '-', k.id)
WHERE d.rn > 1;

ALTER TABLE kb_knowledge_base
    ADD UNIQUE KEY uk_owner_name (owner_id, name, deleted);