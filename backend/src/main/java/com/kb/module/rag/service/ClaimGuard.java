package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

@Slf4j
public final class ClaimGuard {

    private static final Pattern SENTENCE = Pattern.compile("(?<=[。！？!?；;\n])");
    private static final Set<String> RISK = Set.of(
            "考核周期", "重新申请", "再次申请", "补申请", "下一周期", "新周期", "下一个",
            "下一轮", "绿色通道", "特殊通道", "特批", "例外处理", "候补");
    private static final Pattern NEGATIVE = Pattern.compile("(未规定|未明确|没有规定|未查阅到|未涵盖|无法确认|未提及)");

    private ClaimGuard() {
    }

    public static String filter(String answer, List<SearchHit> hits) {
        if (answer == null || answer.isBlank() || hits == null || hits.isEmpty()) {
            return answer;
        }
        boolean risky = false;
        for (String token : RISK) {
            if (answer.contains(token)) {
                risky = true;
                break;
            }
        }
        if (!risky) {
            return answer;
        }
        StringBuilder corpus = new StringBuilder();
        for (SearchHit hit : hits) {
            if (hit.getContent() != null) {
                corpus.append(hit.getContent()).append('\n');
            }
            if (hit.getContext() != null) {
                corpus.append(hit.getContext()).append('\n');
            }
        }
        String text = corpus.toString().replaceAll("[\\s\\u00A0\\u3000]+", "");
        StringBuilder out = new StringBuilder(answer.length());
        for (String sentence : SENTENCE.split(answer, -1)) {
            if (!supported(sentence, text)) {
                log.warn("claim dropped, no evidence in context: {}", sentence.trim());
                continue;
            }
            out.append(sentence);
        }
        String cleaned = out.toString().trim();
        return cleaned.isEmpty() ? "根据当前知识库文档，未查阅到关于该情况的具体规定。" : cleaned;
    }

    private static boolean supported(String sentence, String corpus) {
        if (NEGATIVE.matcher(sentence).find()) {
            return true;
        }
        boolean hasRisk = false;
        for (String token : RISK) {
            if (!sentence.contains(token)) {
                continue;
            }
            hasRisk = true;
            if (corpus.contains(token)) {
                return true;
            }
        }
        return !hasRisk;
    }
}
