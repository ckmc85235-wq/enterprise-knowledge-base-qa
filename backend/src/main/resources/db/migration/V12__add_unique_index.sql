UPDATE kb_document d
JOIN (
    SELECT kb_id, content_hash, deleted, MAX(id) AS keep_id
    FROM kb_document
    WHERE content_hash IS NOT NULL
    GROUP BY kb_id, content_hash, deleted
    HAVING COUNT(*) > 1
) t ON d.kb_id = t.kb_id AND d.content_hash = t.content_hash AND d.deleted = t.deleted
SET d.content_hash = NULL
WHERE d.id <> t.keep_id;

SET @exists := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'kb_document' AND index_name = 'uk_kb_hash');
SET @sql := IF(@exists = 0,
    'ALTER TABLE kb_document ADD UNIQUE KEY uk_kb_hash (kb_id, content_hash, deleted)',
    'SELECT 1');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
