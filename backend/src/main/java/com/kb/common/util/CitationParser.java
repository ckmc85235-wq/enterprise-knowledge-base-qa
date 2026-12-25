package com.kb.common.util;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从模型回答里解析 [1] [2] 引用序号。
 */
public final class CitationParser {

    private static final Pattern CITE = Pattern.compile("\\[(\\d{1,3})]");

    private CitationParser() {}

    /**
     * 清洗答案：剔除指向不存在引用的角标，返回修正后文本与剔除数量。
     * validIndexes 为本次检索真实返回的引用序号集合。
     */
    public static SanitizeResult sanitize(String answer, Set<Integer> validIndexes) {
        if (answer == null || answer.isBlank()) {
            return new SanitizeResult(answer == null ? "" : answer, 0);
        }
        Matcher matcher = CITE.matcher(answer);
        StringBuilder sb = new StringBuilder();
        int removed = 0;
        while (matcher.find()) {
            int n = Integer.parseInt(matcher.group(1));
            if (validIndexes != null && validIndexes.contains(n)) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                removed++;
                matcher.appendReplacement(sb, "");
            }
        }
        matcher.appendTail(sb);
        // 相邻重复角标折叠（模型复读或 ClaimVerifier.pin 统一证据号后可能产生 [1][1]）；非相邻的保留
        String merged = sb.toString();
        for (int i = 0; i < 3; i++) {
            String next = merged.replaceAll("(\\[\\d{1,3}])\\s*\\1", "$1");
            if (next.equals(merged)) {
                break;
            }
            merged = next;
        }
        String fixed = merged.replaceAll(" {2,}", " ").trim();
        return new SanitizeResult(collapseDuplicateSentences(fixed), removed);
    }

    /**
     * 句子级全文去重：模型拒答时常"结论先行+结尾重申"，同一句（如"知识库中没有足够信息。"）
     * 会在开头和结尾各出现一次，中间隔着长分析。任意重复的句子只保留第一次出现。
     */
    public static String collapseDuplicateSentences(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        boolean hadBoilerplate = SHORT_MARK.matcher(text).find() || LONG_SUMMARY.matcher(text).find();
        String cleaned = text.replaceAll("[\\u200B-\\u200D\\uFEFF]", "")
                .replaceAll("[\\s\\u00A0\\u3000]+", " ");
        // 短提示只删标记本身，保留被它劈开的字（"同层次学|资料未覆盖|校" → "同层次学校"）
        cleaned = SHORT_MARK.matcher(cleaned).replaceAll("");
        // 模型自由发挥的长总结整句删除
        cleaned = LONG_SUMMARY.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replaceAll("[，,]{2,}", "，")
                .replaceAll("[。；;]{2,}", "。")
                .replaceAll("\\s+([，。；：！？])", "$1")
                .replaceAll("^[，,；;。\\s]+", "")
                .trim();
        String[] parts = cleaned.split("(?<=[。！？!?；;])");
        StringBuilder out = new StringBuilder();
        List<String> keptKeys = new ArrayList<>();
        for (String part : parts) {
            String t = part.trim();
            if (t.isEmpty()) {
                continue;
            }
            String key = normalizeKey(t);
            if (key.isEmpty()) {
                if (out.length() > 0) {
                    out.append(t);
                }
                continue;
            }
            if (isDuplicate(key, keptKeys)) {
                continue;
            }
            // 超长句 + 兜底措辞：模型缝合失败信号，从这里起整段截断
            if (key.length() > 200 && containsStopWord(key)) {
                break;
            }
            keptKeys.add(key);
            if (out.length() > 0) {
                out.append('\n');
            }
            out.append(t);
        }
        String result = out.toString().trim();
        // 清洗后只剩一句废话（"资料未覆盖其余部分"之类）：退回原始回答，不制造空壳
        return hadBoilerplate && result.length() < 20 ? text : result;
    }

    private static final String[] STOP_WORDS = {
            "资料未覆盖", "资料中未", "未说明", "未提及", "不包含", "无法提供"
    };

    private static boolean containsStopWord(String key) {
        for (String w : STOP_WORDS) {
            if (key.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** 短兜底提示：只删标记，不吞前后正文 */    private static final Pattern SHORT_MARK = Pattern.compile(
            "(?:资料未覆盖其余部分|资料仅提供了?以下内容|资料仅提供)[：:，,。；;\\s]*");

    /** 模型自由发挥的长总结：「关于具体流程，资料中未说明…」「虽然【资料】中未展开…」整句删除 */
    private static final Pattern LONG_SUMMARY = Pattern.compile(
            "(?:关于|虽然|但)?[^。！？\\n]{0,16}资料[】\\])）]?(?:中)?未(?:说明|提及|包含|给出|展开|覆盖)[^。！？\\n]{0,120}(?:等内容|等信息)?[。]?");

    private static String normalizeKey(String sentence) {
        return sentence.replaceAll("\\[\\d{1,3}]", "").replaceAll("[\\s\\u00A0\\u3000]+", "");
    }

    /**
     * 完全相同的句子直接判定重复；长句再做一次近似比对——模型复述时常有个别字差异，
     * 只按字符串相等会漏掉"几乎原样"的复读。短碎片（"围使用"）被已有句子包含时同样丢弃。
     */
    private static final Pattern LIST_ITEM = Pattern.compile("^(?:\\d{1,2}[.、)]|[-*•·])\\s*");

    private static boolean isDuplicate(String key, List<String> keptKeys) {
        boolean listKey = LIST_ITEM.matcher(key).find();
        int from = Math.max(0, keptKeys.size() - 30);
        for (int i = from; i < keptKeys.size(); i++) {
            String prev = keptKeys.get(i);
            if (prev.equals(key)) {
                return true;
            }
            // 列表项结构天然相似（1. 要求… 2. 要求…），只做完全相同判定
            if (listKey || LIST_ITEM.matcher(prev).find()) {
                continue;
            }
            if (key.length() >= 6 && prev.contains(key)) {
                return true;
            }
            if (key.length() >= 20 && prev.length() >= 20
                    && TextSimilarity.jaccard(prev, key) >= 0.95) {
                return true;
            }
        }
        return false;
    }

    public record SanitizeResult(String answer, int removed) {}

    public static List<Integer> parseIndexes(String answer) {
        Set<Integer> ordered = new LinkedHashSet<>();
        if (answer == null || answer.isBlank()) {
            return List.of();
        }
        Matcher matcher = CITE.matcher(answer);
        while (matcher.find()) {
            int n = Integer.parseInt(matcher.group(1));
            if (n > 0) {
                ordered.add(n);
            }
        }
        return new ArrayList<>(ordered);
    }
}
