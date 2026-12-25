package com.kb.module.rag.service;

import com.kb.module.admin.service.ModelConfigService;
import com.kb.module.rag.client.LlmClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * HyDE：先让模型写一段"假设存在于知识库中的条文"，再用它去检索。
 * 用于解决"谈恋爱"与"男女交往文明"这类字面零重叠、语义靠推理才能接上的召回缺口。
 */
@Slf4j
@Component
public class HydeBuilder {

    private static final String SYSTEM = """
            你是《%s》的规章制度起草人。针对下面的问题，写一段可能出现在该知识库文件中的学生行为规范条文：
            用"应当/不得"的正面表述，把口语词换成文件里更可能出现的书面词（例如把"谈恋爱"写成"男女交往"）。
            不超过 100 字，只输出条文正文，不要解释，不要加标题。""";

    private static final int MIN_CHARS = 10;
    private static final int MAX_CHARS = 120;

    private final LlmClient llmClient;
    private final ModelConfigService modelConfigService;

    @Value("${kb.rag.hyde-model:}")
    private String hydeModel = "";

    @Value("${kb.rag.hyde-timeout-ms:2000}")
    private int timeoutMs = 2000;

    @Autowired
    public HydeBuilder(LlmClient llmClient, ModelConfigService modelConfigService) {
        this.llmClient = llmClient;
        this.modelConfigService = modelConfigService;
    }

    HydeBuilder(LlmClient llmClient) {
        this.llmClient = llmClient;
        this.modelConfigService = null;
    }

    /** 生成假设条文；任何异常/超时返回 null，由调用方降级回原查询 */
    public String build(String kbName, String question) {
        if (question == null || question.isBlank()) {
            return null;
        }
        try {
            String raw = llmClient.complete(resolveModel(),
                    List.of(Map.of("role", "system", "content", SYSTEM.formatted(kbName == null ? "知识库" : kbName)),
                            Map.of("role", "user", "content", question)),
                    Duration.ofMillis(timeoutMs), 180, 0.0);
            String cleaned = clean(raw);
            if (cleaned == null) {
                log.warn("hyde produced nothing usable, fallback to query only");
            }
            return cleaned;
        } catch (Exception e) {
            log.warn("hyde failed: {}", e.getMessage());
            return null;
        }
    }

    static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("```[a-zA-Z]*", " ")
                .replaceAll("[「」『』\"'`<>]", "")
                .replaceAll("^\\s*(答|条文|假设条文)[：:]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (s.length() > MAX_CHARS) {
            s = s.substring(0, MAX_CHARS);
        }
        return s.length() < MIN_CHARS ? null : s;
    }

    /** 触发条件：开了开关、向量没降级、首轮精排确实跑过、且最高分低于阈值 */
    public static boolean shouldUse(boolean enabled, boolean degraded, boolean rerankApplied,
                                    double bestScore, double minScore) {
        return enabled && !degraded && rerankApplied && bestScore < minScore;
    }

    private String resolveModel() {
        if (hydeModel != null && !hydeModel.isBlank()) {
            return hydeModel;
        }
        if (modelConfigService != null) {
            return modelConfigService.current().getChatModel();
        }
        return null;
    }
}
