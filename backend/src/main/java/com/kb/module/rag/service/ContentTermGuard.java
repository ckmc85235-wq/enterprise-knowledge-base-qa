package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public final class ContentTermGuard {

    private static final Pattern GENERIC = Pattern.compile(
            "(途径|方式|方法|流程|条件|要求|规定|情况|内容|标准|政策|制度|渠道|办法)");
    private static final Pattern NOISE = Pattern.compile(
            "(的|了|吗|呢|吧|有哪些|哪些|怎么|如何|可以|能否|是否|需要|什么|请问|一下|介绍|说明)");
    private static final Map<String, String[]> ALIAS = Map.of(
            "考研", new String[]{"研究生", "硕士"},
            "保研", new String[]{"推免", "免试"},
            "开车", new String[]{"机动车", "车辆"},
            "养猫", new String[]{"宠物"},
            "养狗", new String[]{"宠物"});

    private ContentTermGuard() {
    }

    public static List<SearchHit> filter(String question, List<SearchHit> hits) {
        List<String> terms = terms(question);
        if (terms.isEmpty() || hits == null || hits.isEmpty()) {
            return hits;
        }
        List<SearchHit> kept = new ArrayList<>();
        for (SearchHit hit : hits) {
            String text = text(hit);
            for (String term : terms) {
                if (text.contains(term)) {
                    kept.add(hit);
                    break;
                }
            }
        }
        return kept.isEmpty() ? hits : kept;
    }

    static List<String> terms(String question) {
        if (question == null || !GENERIC.matcher(question).find()) {
            return List.of();
        }
        String stripped = GENERIC.matcher(question).replaceAll(" ");
        stripped = NOISE.matcher(stripped).replaceAll(" ");
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        for (String token : stripped.split("[^\\p{IsHan}A-Za-z0-9]+")) {
            String value = token.trim();
            if (value.length() >= 2 && value.length() <= 12) {
                terms.add(value);
                String[] aliases = ALIAS.get(value);
                if (aliases != null) {
                    terms.addAll(List.of(aliases));
                }
            }
            if (terms.size() >= 6) {
                break;
            }
        }
        return new ArrayList<>(terms);
    }

    private static String text(SearchHit hit) {
        String text = hit.getContent();
        if (text == null || text.isBlank()) {
            text = hit.getContext();
        }
        return text == null ? "" : text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
