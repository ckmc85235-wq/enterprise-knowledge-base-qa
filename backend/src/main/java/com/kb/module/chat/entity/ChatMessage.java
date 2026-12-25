package com.kb.module.chat.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_chat_message")
public class ChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long sessionId;

    private String role;

    private String content;

    private String refs;

    private String timings;

    private String feedback;

    // updateStrategy=ALWAYS：改赞/无理由时必须把 null 写回库，否则旧的踩理由会残留
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String feedbackReason;

    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String feedbackNote;

    private LocalDateTime createTime;
}
