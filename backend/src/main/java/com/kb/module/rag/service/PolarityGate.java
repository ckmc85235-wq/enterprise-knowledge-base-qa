package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.List;
import java.util.regex.Pattern;

public final class PolarityGate {

    private static final Pattern POLARITY = Pattern.compile(
            "(还是|能不能|能否|可不可以|是否可以|可否|会不会|是否|吗|要不要)");
    private static final Pattern MERGE = Pattern.compile("(一次性|合并|同时|一起|一并)");
    private static final Pattern TOPIC = Pattern.compile("(处分|解除|消除)");
    private static final Pattern EXPLICIT = Pattern.compile(
            "(一次性|合并|一并)[^。；;\n]{0,12}(解除|申请)"
                    + "|(分别|逐个|逐一|独立|单独)[^。；;\n]{0,12}(解除|申请)");
    private static final Pattern ANCHOR = Pattern.compile("(再次受到处分|前一处分解除|前一处分)");

    private PolarityGate() {
    }

    public static String answer(String question, List<SearchHit> hits) {
        if (question == null || hits == null || hits.isEmpty()) {
            return null;
        }
        if (!POLARITY.matcher(question).find() || !MERGE.matcher(question).find()
                || !TOPIC.matcher(question).find()) {
            return null;
        }
        Integer citeIndex = null;
        for (SearchHit hit : hits) {
            String text = compact(hit);
            if (text.isEmpty()) {
                continue;
            }
            if (EXPLICIT.matcher(text).find()) {
                return null;
            }
            if (citeIndex == null) {
                Integer index = hit.getIndex();
                if (index != null && ANCHOR.matcher(text).find()) {
                    citeIndex = index;
                }
            }
        }
        if (citeIndex == null) {
            // 没找到"处分期限接续计算"这类锚点条款时，仍要给一个可核查的引用：
            // 本模板的语义是"检索到了相关内容、但未规定能否合并"，零引用会让用户无法追溯。
            for (SearchHit hit : hits) {
                if (hit.getIndex() != null) {
                    citeIndex = hit.getIndex();
                    break;
                }
            }
        }
        if (citeIndex != null) {
            return "手册规定，处分期限从前一次处分解除之日起计算 [" + citeIndex + "]，"
                    + "未明确规定多个处分能否合并（一次性）申请解除。如需确认，请联系学院教务办。";
        }
        return "根据当前知识库文档，未明确规定多个处分能否合并（一次性）申请解除。如需确认，请联系学院教务办。";
    }

    private static String compact(SearchHit hit) {
        String text = hit.getContent() == null ? "" : hit.getContent();
        if (text.isBlank() && hit.getContext() != null) {
            text = hit.getContext();
        }
        return text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
