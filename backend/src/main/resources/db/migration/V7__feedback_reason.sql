-- 反馈理由：点踩时记录原因分类与补充说明，用于后台聚合统计与知识库优化
-- reason 取值：WRONG_ANSWER / WRONG_CONTENT / OUTDATED / BAD_CITATION / NOT_FOUND / OTHER
ALTER TABLE kb_chat_message
    ADD COLUMN feedback_reason VARCHAR(32) NULL COMMENT '点踩原因分类',
    ADD COLUMN feedback_note VARCHAR(255) NULL COMMENT '点踩补充说明';