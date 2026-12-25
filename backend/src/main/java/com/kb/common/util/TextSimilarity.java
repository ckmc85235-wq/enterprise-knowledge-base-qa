package com.kb.common.util;

import java.util.HashSet;
import java.util.Set;

/**
 * 轻量文本相似度工具（字符级，零第三方依赖）。
 * 中文按字符切分——对"换说法的追问"字符级 Jaccard 已足够区分，无需引入分词器。
 */
public final class TextSimilarity {

    private TextSimilarity() {
    }

    /** 归一化：去空白与常见中英文标点，转小写 */
    private static String normalize(String s) {
        if (s == null) {
            return "";
        }
        return s.replaceAll("[\\s\\p{Punct}\\u3000-\\u303F\\uFF00-\\uFFEF]+", "")
                .toLowerCase();
    }

    /** 字符集合级 Jaccard 相似度：交集 / 并集（0~1） */
    public static double jaccard(String a, String b) {
        Set<Character> sa = toCharSet(a);
        Set<Character> sb = toCharSet(b);
        if (sa.isEmpty() || sb.isEmpty()) {
            return 0;
        }
        Set<Character> intersection = new HashSet<>(sa);
        intersection.retainAll(sb);
        Set<Character> union = new HashSet<>(sa);
        union.addAll(sb);
        return (double) intersection.size() / union.size();
    }

    /** 最长公共子串长度 / 较短串长度（0~1） */
    public static double lcs(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        int[][] dp = new int[x.length() + 1][y.length() + 1];
        int best = 0;
        for (int i = 1; i <= x.length(); i++) {
            for (int j = 1; j <= y.length(); j++) {
                if (x.charAt(i - 1) == y.charAt(j - 1)) {
                    dp[i][j] = dp[i - 1][j - 1] + 1;
                    best = Math.max(best, dp[i][j]);
                }
            }
        }
        return (double) best / Math.min(x.length(), y.length());
    }

    private static Set<Character> toCharSet(String s) {
        String n = normalize(s);
        Set<Character> set = new HashSet<>();
        for (char c : n.toCharArray()) {
            set.add(c);
        }
        return set;
    }
}
