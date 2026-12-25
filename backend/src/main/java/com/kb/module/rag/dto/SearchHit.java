package com.kb.module.rag.dto;

import lombok.Data;

@Data
public class SearchHit {

    private Long chunkId;
    private Long kbId;
    private Long documentId;
    private String documentTitle;
    private String content;
    private String heading;
    private Integer pageNo;
    private Double score;
    private Double similarity;
    /** Small-to-Big：当前块 + 前后相邻块拼成的连贯上下文，仅用于组装 Prompt */
    private String context;
    private Integer index;
}
