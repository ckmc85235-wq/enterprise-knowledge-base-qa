package com.kb.module.chat.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.kb.module.chat.entity.ChatSession;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatSessionMapper extends BaseMapper<ChatSession> {

    /** 按库物理删除会话（含已逻辑删除的行），用于删库级联 */
    @Delete("DELETE FROM kb_chat_session WHERE kb_id = #{kbId}")
    int forceDeleteByKbId(@Param("kbId") Long kbId);
}
