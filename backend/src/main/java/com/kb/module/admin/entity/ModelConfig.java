package com.kb.module.admin.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("kb_model_config")
public class ModelConfig {

    @TableId
    private Long id;

    private String chatModel;

    private String embeddingModel;

    private String rerankModel;

    @JsonIgnore
    private String chatApiKeyCipher;

    @JsonIgnore
    private String embeddingApiKeyCipher;

    @JsonIgnore
    private String rerankApiKeyCipher;

    @TableField(exist = false)
    private String chatApiKey;

    @TableField(exist = false)
    private String embeddingApiKey;

    @TableField(exist = false)
    private String rerankApiKey;

    private Integer chunkSize;

    private Integer chunkOverlap;

    private Integer retrieveTopK;

    private Integer rrfK;

    private Integer rerankTopN;

    private Integer promptTopN;

    private Integer enableRerank;

    private Integer enableRewrite;

    private Integer rateLimitPerMin;

    private LocalDateTime updateTime;
}
