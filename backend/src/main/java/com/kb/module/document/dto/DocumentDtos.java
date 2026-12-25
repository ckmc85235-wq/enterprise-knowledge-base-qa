package com.kb.module.document.dto;

import lombok.Data;

import java.time.LocalDateTime;

public class DocumentDtos {

    @Data
    public static class DocumentVO {
        private Long id;
        private Long kbId;
        private String title;
        private String fileName;
        private String fileType;
        private Long fileSize;
        private String parseStatus;
        private String parseError;
        private Integer chunkCount;
        /** 块均长与短块占比：入库体检用，异常时前端标黄 */
        private Integer avgChunkLen;
        private Double smallChunkRatio;
        private Long lastCostMs;
        private LocalDateTime createTime;
    }

    @Data
    public static class ChunkVO {
        private Long id;
        private Integer chunkIndex;
        private String heading;
        private Integer pageNo;
        private Integer charCount;
        private String content;
    }

    @Data
    public static class ParseLogVO {
        private Long id;
        private Long documentId;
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
}
