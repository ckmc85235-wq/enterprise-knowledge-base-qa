package com.kb.module.ingestion.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_chunk")
public class KbChunk {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long kbId;

    private Long documentId;

    private Integer chunkIndex;

    private String content;

    private String heading;

    private Integer pageNo;

    private Integer charCount;

    private LocalDateTime createTime;
}
