package com.kb.module.chat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

public class ChatDtos {

    @Data
    public static class SessionCreate {
        @NotNull(message = "kbId required")
        private Long kbId;
        @Size(max = 100, message = "标题不能超过 100 字")
        private String title;
    }

    @Data
    public static class SessionVO {
        private Long id;
        private Long kbId;
        private String kbName;
        private String title;
        private LocalDateTime updateTime;
    }

    @Data
    public static class MessageVO {
        private Long id;
        private String role;
        private String content;
        private String refs;
        private String timings;
        private String feedback;
        private String reason;
        private String note;
        private LocalDateTime createTime;
    }

    @Data
    public static class StreamRequest {
        private Long sessionId;
        @NotNull(message = "kbId required")
        private Long kbId;
        @NotBlank(message = "问题不能为空")
        @Size(max = 1000, message = "提问内容不能超过 1000 字")
        private String question;
        /** 直接针对某篇文档提问：跳过追问改写，避免无意义的"已优化为"灰字 */
        private Boolean directDocAsk;
    }

    @Data
    public static class FeedbackRequest {
        @NotBlank(message = "feedback required")
        private String feedback;
        private String reason;
        @Size(max = 200, message = "补充说明不超过 200 字")
        private String note;
    }

    @Data
    public static class RetrieveRequest {
        @NotBlank(message = "query required")
        @Size(max = 200, message = "检索词不能超过 200 字")
        private String query;
        private Integer topK;
    }

    @Data
    public static class Citation {
        private Integer index;
        private Long chunkId;
        private Long documentId;
        private String documentTitle;
        private Integer pageNo;
        private String heading;
        private Double score;
        private Double similarity;
        private String content;
        /** 答案实际引用的那句原文（逐字），用于卡片内定位高亮；为空表示该片段未被逐字引用 */
        private String quote;
        private List<ArticleRange> articleRanges;
    }

    @Data
    public static class ArticleRange {
        private String no;
        private Integer start;
        private Integer end;
        /** 命中答案所引内容的条款：前端高亮窗口以此为锚点，null 表示未评估 */
        private Boolean primary;
    }

    @Data
    public static class FeedbackItem {
        private Long messageId;
        private Long sessionId;
        private String question;
        private String answer;
        private String feedback;
        private String reason;
        private String note;
        private LocalDateTime createTime;
    }

    @Data
    public static class FeedbackToKbRequest {
        @NotNull(message = "kbId required")
        private Long kbId;
    }

    public record HistoryTurn(String role, String content) {}

    public static class Empty {
        private List<String> ignored;
    }
}
