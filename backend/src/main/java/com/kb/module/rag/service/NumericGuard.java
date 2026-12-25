package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数值闭集：答案里出现的每个阿拉伯数值，必须在被引用的条款中原样存在。
 *
 * <p>实测「故意毁坏财物罪通常五千元以上」——五千元来自用户手册和另外两个法律库，
 * 刑法文档里一次都没有。模型把别处的数额标准套了过来，判官也判不出来，
 * 因为条款里确实有各种数额，只是不在这一条。
 *
 * <p>只处理元、万元、%、个月、学时五种单位；中文数字（五千元）需要转写，误杀率高，不做。
 */
public final class NumericGuard {

    private static final Pattern NUM = Pattern.compile("\\d+(?:[.,]\\d+)?\\s*(?:万元|元|%|％|个月|学时)");

    private static final String PLACEHOLDER = "（具体数额资料未规定）";

    private NumericGuard() {
    }

    public static String check(String answer, List<SearchHit> hits) {
        if (answer == null || answer.isBlank() || hits == null || hits.isEmpty()) {
            return answer;
        }
        Set<String> allowed = new HashSet<>();
        StringBuilder corpus = new StringBuilder();
        for (SearchHit hit : hits) {
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            if (text == null) {
                continue;
            }
            corpus.append(text.replaceAll("\\s+", ""));
        }
        Matcher m = NUM.matcher(corpus);
        while (m.find()) {
            allowed.add(normalize(m.group()));
        }
        Matcher inAnswer = NUM.matcher(answer);
        StringBuilder out = new StringBuilder();
        int last = 0;
        int marked = 0;
        while (inAnswer.find()) {
            String value = normalize(inAnswer.group());
            if (allowed.contains(value) || allowed.contains(value.replaceAll("[.,]", ""))
                    || allowed.contains(chinese(value))) {
                continue;
            }
            out.append(answer, last, inAnswer.start()).append(PLACEHOLDER);
            last = inAnswer.end();
            marked++;
        }
        if (marked == 0) {
            return answer;
        }
        out.append(answer.substring(last));
        return out.toString();
    }

    private static String normalize(String raw) {
        return raw.replaceAll("[\\s，,]", "");
    }

    /** 「9个月」与「九个月」应视为同一数值：把阿拉伯数字换成中文数词再比一次 */
    private static String chinese(String value) {
        Matcher m = Pattern.compile("^(\\d{1,3})(.*)$").matcher(value);
        if (!m.matches()) {
            return value;
        }
        int n = Integer.parseInt(m.group(1));
        String[] digit = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};
        String cn;
        if (n < 10) {
            cn = digit[n];
        } else if (n < 20) {
            cn = "十" + (n % 10 == 0 ? "" : digit[n % 10]);
        } else if (n < 100) {
            cn = digit[n / 10] + "十" + (n % 10 == 0 ? "" : digit[n % 10]);
        } else {
            cn = value;
        }
        return cn + m.group(2);
    }
}
