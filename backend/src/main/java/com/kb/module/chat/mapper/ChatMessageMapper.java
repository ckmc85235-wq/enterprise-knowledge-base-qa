package com.kb.module.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kb.module.chat.entity.ChatMessage;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {

    /** 按库物理删除全部消息（关联会话取 kbId，覆盖已逻辑删除的会话），用于删库级联 */
    @Delete("DELETE FROM kb_chat_message WHERE session_id IN (SELECT id FROM kb_chat_session WHERE kb_id = #{kbId})")
    int forceDeleteByKbId(@Param("kbId") Long kbId);
}
