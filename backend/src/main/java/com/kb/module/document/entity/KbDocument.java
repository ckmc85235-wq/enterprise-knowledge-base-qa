package com.kb.module.document.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_document")
public class KbDocument {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long kbId;

    private String title;

    private String fileName;

    private String objectName;

    private Long fileSize;

    private String fileType;

    private Long uploaderId;

    private String parseStatus;

    private String parseError;

    private Integer chunkCount;

    private String contentHash;

    @TableLogic
    private Integer deleted;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
