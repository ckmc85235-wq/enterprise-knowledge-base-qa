package com.kb.module.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_parse_log")
public class ParseLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long documentId;

    private Long kbId;

    private String status;

    private Long downloadMs;

    private Long parseMs;

    private Long chunkMs;

    private Long embedMs;

    private Long storeDbMs;

    private Long storeIndexMs;

    private Long totalMs;

    private Integer chunkCount;

    private String errorMessage;

    private LocalDateTime createTime;
}
