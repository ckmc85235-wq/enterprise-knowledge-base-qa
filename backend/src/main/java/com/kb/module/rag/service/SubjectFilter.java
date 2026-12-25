package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.ArrayList;
import java.util.List;

public final class SubjectFilter {

    private static final String[] STAFF = {"招生工作人员", "工作人员", "教职工", "教师", "考官"};
    private static final String[] CANDIDATE = {"考生"};

    /**
     * 身份词：问题里出现哪个，块里就必须也出现。
     *
     * <p>问「我是新生可以直接申请吗」，检索会召回「毕业年级上海生源本科生…可申请走读」，
     * 模型据此答「可以申请」——主体从新生换成了毕业年级，答案正好相反。
     * 只收窄到这类不会被「学生」泛化的词，避免把问「本科生」的题全过滤掉。
     */
    private static final String[] IDENTITY = {"新生", "研究生", "博士生", "硕士生", "毕业生", "毕业年级",
            "转专业", "休学", "退学", "辅修", "留学生", "预科生"};

    private SubjectFilter() {
    }

    public static List<SearchHit> filter(String question, List<SearchHit> hits) {
        if (question == null || hits == null || hits.isEmpty() || staffQuestion(question)) {
            return hits;
        }
        List<SearchHit> kept = new ArrayList<>();
        for (SearchHit hit : hits) {
            String text = text(hit);
            if (!text.contains("学生") && (containsAny(text, STAFF) || containsAny(text, CANDIDATE))) {
                continue;
            }
            kept.add(hit);
        }
        if (kept.isEmpty()) {
            return hits;
        }
        List<String> identities = identities(question);
        if (identities.isEmpty()) {
            return kept;
        }
        List<SearchHit> matched = new ArrayList<>();
        for (SearchHit hit : kept) {
            String text = text(hit);
            for (String identity : identities) {
                if (text.contains(identity)) {
                    matched.add(hit);
                    break;
                }
            }
        }
        return matched.isEmpty() ? kept : matched;
    }

    private static List<String> identities(String question) {
        List<String> found = new ArrayList<>();
        for (String identity : IDENTITY) {
            if (question.contains(identity)) {
                found.add(identity);
            }
        }
        return found;
    }

    private static boolean staffQuestion(String question) {
        return question.contains("老师") || question.contains("教师")
                || question.contains("教职工") || question.contains("工作人员");
    }

    private static boolean containsAny(String text, String[] words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String text(SearchHit hit) {
        String text = hit.getContent();
        if (text == null || text.isBlank()) {
            text = hit.getContext();
        }
        return text == null ? "" : text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
