package com.kb.module.admin.dto;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

public class JudgeDtos {

    @Data
    public static class RunResponse {
        private String taskId;
        private int total;
    }

    @Data
    public static class Row {
        private int idx;
        private String group;
        private String question;
        private String keyword;
        private boolean hit;
        private boolean refusal;
        private boolean correctRefusal;
        private String verdict;
        private Integer faithfulness;
        private Integer relevancy;
        private String unsupportedClaims;
        private String reason;
        private String answer;
        private String fragments;
        private long retrievalMs;
        private long genMs;
        private String error;
        private String judgeError;
    }

    @Data
    public static class GroupSummary {
        private String group;
        private int samples;
        private int hits;
        private double hitRate;
        private int refusals;
        private int correctRefusals;
        private int judged;
        private Double avgFaithfulness;
        private Double avgRelevancy;
        private double avgRetrievalMs;
        private double avgGenMs;
        private int judgeErrors;
    }

    @Data
    public static class TaskStatus {
        private String taskId;
        private Long kbId;
        private String status;
        private int total;
        private int done;
        private int judgeErrors;
        private LocalDateTime startedAt;
        private LocalDateTime finishedAt;
        private Long elapsedMs;
        private String error;
        private long judgePromptTokens;
        private long judgeCompletionTokens;
        private List<GroupSummary> summary;
    }
}
