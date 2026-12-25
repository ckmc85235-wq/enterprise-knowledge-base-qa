-- 知识库主题色：为空时前端回退到按 id 哈希生成的默认色
ALTER TABLE kb_knowledge_base
    ADD COLUMN theme_color VARCHAR(16) NULL AFTER icon;
