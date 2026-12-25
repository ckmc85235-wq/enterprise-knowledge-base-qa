package com.kb.module.kb.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_join_request")
public class KbJoinRequest {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long kbId;

    private Long userId;

    private String reason;

    private String status;

    private LocalDateTime createTime;

    private LocalDateTime reviewTime;

    private Long reviewerId;
}
