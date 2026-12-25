package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AnswerabilityGate {

    private static final Pattern BOUNDARY = Pattern.compile(
            "(逾期|超期|过期|错过|期限后|到期后|届满后|期限届满后|超过[^。？?]{0,8}期限)");
    private static final Pattern TOPIC = Pattern.compile("(申请|解除|消除|办理|补)");
    private static final Pattern COVERAGE = Pattern.compile(
            "(逾期|超期|过期|视为放弃|不再受理|不予受理|补申请|重新申请)[^。；;\n]{0,24}(解除|申请|处分)"
                    + "|(解除|申请|处分)[^。；;\n]{0,24}(逾期|超期|过期|视为放弃|不再受理|不予受理|补申请|重新申请)");
    private static final Pattern DEADLINE = Pattern.compile("(到期前|届满前)[^。；;\n]{0,10}?(\\d{1,2})\\s*日");

    private AnswerabilityGate() {
    }

    public static String answer(String question, List<SearchHit> hits) {
        if (question == null || hits == null || hits.isEmpty()) {
            return null;
        }
        if (!BOUNDARY.matcher(question).find() || !TOPIC.matcher(question).find()) {
            return null;
        }
        String days = null;
        Integer citeIndex = null;
        for (SearchHit hit : hits) {
            String text = compact(hit);
            if (text.isEmpty()) {
                continue;
            }
            if (COVERAGE.matcher(text).find()) {
                return null;
            }
            if (days == null) {
                Matcher deadline = DEADLINE.matcher(text);
                if (deadline.find()) {
                    days = deadline.group(2);
                    citeIndex = hit.getIndex();
                }
            }
        }
        if (days != null && citeIndex != null) {
            return "手册只规定应在处分期限到期前 " + days + " 日内提出申请 [" + citeIndex + "]，"
                    + "未规定逾期后的补申请或重新申请。如需确认，请联系学院教务办。";
        }
        return "根据当前知识库文档，未查阅到关于逾期后补申请或重新申请的具体规定。如需确认，请联系学院教务办。";
    }

    private static String compact(SearchHit hit) {
        String text = hit.getContent() == null ? "" : hit.getContent();
        if (text.isBlank() && hit.getContext() != null) {
            text = hit.getContext();
        }
        return text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
