ALTER TABLE kb_chat_message ADD COLUMN timings VARCHAR(255) DEFAULT NULL COMMENT '耗时统计 JSON（rewrite/retrieval/firstToken/generate/total ms）';
