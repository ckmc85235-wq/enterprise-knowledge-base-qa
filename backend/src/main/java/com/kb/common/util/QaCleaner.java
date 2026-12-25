package com.kb.common.util;

/**
 * 点赞优质问答的清洗与结构化：
 * 原始回答含 markdown 符号、引用角标、偶发重复句，直接入库会污染语料。
 * 本类输出可直接导入知识库的标准格式（带验证元数据头），不合格的拒答/过短内容直接拒绝。
 */
public final class QaCleaner {

    /** 拒答模板关键词——拒答回答没有沉淀价值 */
    private static final String[] REFUSAL_MARKS = {
            "没有足够信息", "没有相关信息", "未检索到相关", "知识库中没有", "无法回答", "未找到相关"
    };

    /** 回答清洗后的最短有效长度（低于此值视为无沉淀价值） */
    private static final int MIN_ANSWER_LEN = 20;

    private QaCleaner() {}

    public record Cleaned(String title, String body, boolean valid, String rejectReason) {}

    public static Cleaned clean(String question, String answer) {
        String q = question == null ? "" : question.trim();
        String a = answer == null ? "" : answer.trim();
        if (q.isEmpty()) {
            return new Cleaned("", "", false, "问题为空");
        }
        for (String mark : REFUSAL_MARKS) {
            if (a.contains(mark)) {
                return new Cleaned("", "", false, "拒答回答无沉淀价值");
            }
        }
        if (a.length() < MIN_ANSWER_LEN) {
            return new Cleaned("", "", false, "回答过短（不足 " + MIN_ANSWER_LEN + " 字）");
        }

        // 清洗回答：去 markdown 强调符 → 去引用角标 → 折叠重复句 → 压缩空行
        String body = a
                .replaceAll("\\*\\*([^*]+)\\*\\*", "$1")
                .replaceAll("(?<!\\*)\\*(?!\\*)", "")
                .replaceAll("\\s*\\[\\d{1,3}]\\s*", "")
                .replaceAll(" {2,}", " ");
        body = CitationParser.collapseDuplicateSentences(body);
        body = body.replaceAll("\n{3,}", "\n\n").trim();
        if (body.length() < MIN_ANSWER_LEN) {
            return new Cleaned("", "", false, "清洗后回答过短");
        }

        String title = q.length() > 60 ? q.substring(0, 60) : q;
        String date = java.time.LocalDate.now().toString();
        String formatted = "【验证状态】用户点赞 · AI 审核通过\n"
                + "【入库日期】" + date + "\n"
                + "【问题】" + q + "\n"
                + "【回答】" + body + "\n";
        return new Cleaned(title, formatted, true, null);
    }
}
