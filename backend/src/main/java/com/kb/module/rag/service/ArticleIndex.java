package com.kb.module.rag.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ArticleIndex {

    public record Range(String no, int start, int end) {
    }

    private static final Pattern ARTICLE = Pattern.compile("第[一二三四五六七八九十百零\\d]{1,6}条");

    private ArticleIndex() {
    }

    public static List<Range> parse(String content) {
        List<Range> ranges = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return ranges;
        }
        Matcher matcher = ARTICLE.matcher(content);
        List<int[]> found = new ArrayList<>();
        List<String> numbers = new ArrayList<>();
        while (matcher.find()) {
            found.add(new int[]{matcher.start(), matcher.end()});
            numbers.add(matcher.group());
            if (found.size() >= 30) {
                break;
            }
        }
        for (int i = 0; i < found.size(); i++) {
            int start = found.get(i)[0];
            int end = i + 1 < found.size() ? found.get(i + 1)[0] : content.length();
            ranges.add(new Range(numbers.get(i), start, end));
        }
        return ranges;
    }

    /**
     * 从块内多个条款中选出与引用句最相符的一条（用于高亮锚点）。
     * 匹配优先级：① 引用句写明条号 → 直接命中；② 碎片原文包含 + 罪名/标题实体覆盖打分。
     * 证据不足返回 null，调用方保持默认锚点（块内首条）。
     */
    public static Range selectPrimary(String content, List<Range> ranges, String citingText) {
        if (content == null || content.isBlank() || ranges == null || ranges.size() <= 1
                || citingText == null || citingText.isBlank()) {
            return null;
        }
        String normCiting = normalize(citingText);
        // ① 条号直接命中
        Matcher m = ARTICLE.matcher(normCiting);
        while (m.find()) {
            for (Range r : ranges) {
                if (r.no().equals(m.group())) {
                    return r;
                }
            }
        }
        // ② 打分：碎片原文包含（每字 1 分）+ 实体命中（如“故意伤害罪”，15 分）
        int[] score = new int[ranges.size()];
        List<String> bodies = new ArrayList<>();
        for (Range r : ranges) {
            int end = Math.min(r.end(), content.length());
            bodies.add(normalize(r.start() < content.length() ? content.substring(r.start(), end) : ""));
        }
        for (String frag : fragments(citingText)) {
            String nf = normalize(frag);
            if (nf.length() < 10) {
                continue;
            }
            for (int i = 0; i < ranges.size(); i++) {
                if (bodies.get(i).contains(nf)) {
                    score[i] += nf.length();
                }
            }
        }
        for (String entity : entities(citingText)) {
            for (int i = 0; i < ranges.size(); i++) {
                if (bodies.get(i).contains(entity)) {
                    score[i] += 15;
                }
            }
        }
        int best = -1;
        int bestScore = 0;
        for (int i = 0; i < score.length; i++) {
            if (score[i] > bestScore) {
                bestScore = score[i];
                best = i;
            }
        }
        return best >= 0 && bestScore >= 10 ? ranges.get(best) : null;
    }

    /** 引用句拆碎：先去掉角标，再按标点切开；只留原长 ≥8 的碎片 */
    static List<String> fragments(String citingText) {
        List<String> out = new ArrayList<>();
        for (String frag : citingText.replaceAll("\\[\\d{1,3}]", "").split("[。；！？，、\\n\\r\\t\"“”《》()（）]")) {
            if (frag.trim().length() >= 8) {
                out.add(frag.trim());
            }
        }
        return out;
    }

    /** 实体词：句中出现的“X罪”（剥掉“构成/涉嫌”等动词前缀，排除通用词）与【X】引注 */
    static List<String> entities(String citingText) {
        List<String> out = new ArrayList<>();
        Matcher crime = Pattern.compile("[\\u4e00-\\u9fa5]{2,9}罪").matcher(citingText);
        while (crime.find()) {
            String term = crime.group();
            term = term.replaceFirst("^(构成|属于|是|涉嫌|触犯|定为|应当定|以)+", "");
            if (term.length() >= 4 && term.endsWith("罪") && !term.endsWith("犯罪")) {
                out.add(term);
            }
        }
        Matcher bracket = Pattern.compile("【([^】]{2,12})】").matcher(citingText);
        while (bracket.find()) {
            out.add(bracket.group(1));
        }
        return out;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
