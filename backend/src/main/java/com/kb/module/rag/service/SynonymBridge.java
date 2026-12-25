package com.kb.module.rag.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 轻量同义词桥接：把用户口语里的具体词换成制度/文档更可能出现的上位词。
 *
 * 解决的是"词不达意"里最便宜的一类：用户问"宿舍可以养猫吗"，手册写的是"禁止饲养宠物"。
 * 向量检索对这类上下位关系不稳定、重排分也低，于是要么被 CRAG 拒答，要么被迫动用 HyDE（约 1.5 秒）。
 * 这里只做纯字符串替换，零网络、零模型，耗时在微秒级。
 *
 * 两个用途：
 * 1) 追加一路检索查询（"宿舍可以养宠物吗"），把上位词命中的分块拉进候选池；
 * 2) 拼进重排查询（原问题 + "宠物"），让重排模型在打分时也能看到上位词——
 *    否则候选池里有了分块，分数依然是按原问题打的，CRAG 仍会判无关。
 *
 * 边界：命中词已被上位词包含时不做替换；有歧义的复合词（熊猫）不替换。
 */
public final class SynonymBridge {

    /** query 为替换后的完整问句；terms 为命中的上位词，用于拼重排查询 */
    public record Expansion(String query, List<String> terms) {
    }

    /**
     * 一次桥接的完整产出：追加后的查询列表（同义词路插在第 2 位，保证进入 4 路上限）、
     * 用于重排的查询、以及命中详情（供日志/埋点）。
     */
    public record Plan(List<String> queries, String rerankQuery, Expansion expansion) {
    }

    private record Rule(String from, String to, String term, String blocked) {
    }

    private static final List<Rule> RULES = List.of(
            // 宠物类：手册通常写"宠物/饲养动物"，很少写具体物种
            new Rule("猫咪", "宠物", "宠物", null),
            new Rule("小猫", "宠物", "宠物", null),
            new Rule("猫", "宠物", "宠物", "熊猫"),
            new Rule("狗狗", "宠物", "宠物", null),
            new Rule("小狗", "宠物", "宠物", null),
            new Rule("狗", "宠物", "宠物", "热狗"),
            new Rule("兔子", "宠物", "宠物", null),
            new Rule("仓鼠", "宠物", "宠物", null),
            new Rule("鹦鹉", "宠物", "宠物", null),
            new Rule("乌龟", "宠物", "宠物", null),
            new Rule("小动物", "宠物", "宠物", null),
            // 交通类：手册写"机动车/车辆管理"，口语是"开车"
            new Rule("驾驶汽车", "驾驶机动车", "机动车", null),
            new Rule("开车", "驾驶机动车", "机动车", null),
            new Rule("驾车", "驾驶机动车", "机动车", null),
            new Rule("汽车", "机动车", "机动车", null),
            // 外卖类：手册常写"外卖配送/餐饮服务"
            new Rule("点外卖", "点外卖配送", "配送", null),
            new Rule("外卖", "外卖配送", "配送", null)
    );

    private SynonymBridge() {
    }

    /**
     * 无命中、或替换后与原句相同，返回 null（调用方据此完全不增加检索路数）。
     */
    public static Expansion expand(String question) {
        if (question == null || question.isBlank()) {
            return null;
        }
        String out = question;
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        for (Rule rule : RULES) {
            if (!out.contains(rule.from())) {
                continue;
            }
            if (rule.blocked() != null && out.contains(rule.blocked())) {
                continue;
            }
            // 已经用了上位词就不再替换，避免"宠物宠物"
            if (out.contains(rule.to())) {
                continue;
            }
            out = out.replace(rule.from(), rule.to());
            terms.add(rule.term());
        }
        if (terms.isEmpty() || out.equals(question)) {
            return null;
        }
        return new Expansion(out, new ArrayList<>(terms));
    }

    /**
     * 重排查询 = 原问题 + 命中的上位词。
     * 保留原词是为了不让"猫"这类具体词的信息在重排时丢失。
     */
    public static String rerankQuery(String question, Expansion expansion) {
        if (expansion == null) {
            return question;
        }
        return question + " " + String.join(" ", expansion.terms());
    }

    /**
     * 把同义词桥接接到多查询列表上。
     * 改写后的主查询若已抹掉具体词，就退回用户原话再试一次；都没命中则原样返回，不增加任何检索开销。
     */
    public static Plan plan(List<String> queries, String question) {
        List<String> base = queries == null ? new ArrayList<>() : new ArrayList<>(queries);
        // 常见同音/形近错字：用户打「计过了还能消吗」时，BM25 找不到「记过」。
        // 只做词级替换并额外开一路，不改原查询，避免把正确输入改错。
        String fixed = fixTypo(question);
        if (fixed != null && !base.contains(fixed)) {
            base.add(0, fixed);
        }
        if (base.isEmpty()) {
            String q = question == null ? "" : question;
            Expansion only = expand(q);
            return new Plan(base, rerankQuery(q, only), only);
        }
        queries = base;
        String main = queries.get(0);
        Expansion expansion = expand(main);
        if (expansion == null && question != null && !question.equals(main)) {
            expansion = expand(question);
        }
        if (expansion == null) {
            return new Plan(queries, main, null);
        }
        List<String> merged = new ArrayList<>(queries);
        if (!merged.contains(expansion.query())) {
            // 插在 1 位：multiQueryRetrieve 只保留前 4 路，扩写变体可以丢，同义词这一路不能丢
            merged.add(Math.min(1, merged.size()), expansion.query());
        }
        return new Plan(merged, rerankQuery(main, expansion), expansion);
    }

    private static final Map<String, String> TYPO = new HashMap<>();

    static {
        TYPO.put("计过", "记过");
        TYPO.put("处份", "处分");
        TYPO.put("讲学金", "奖学金");
        TYPO.put("奖学经", "奖学金");
        TYPO.put("宿社", "宿舍");
        TYPO.put("矿课", "旷课");
        TYPO.put("做弊", "作弊");
        TYPO.put("推学", "退学");
        TYPO.put("留校查看", "留校察看");
        TYPO.put("学位正", "学位证");
        TYPO.put("记律", "纪律");
        TYPO.put("辅道员", "辅导员");
    }

    /** 纠正常见错字，返回纠正后的文本；没有命中返回 null */
    static String fixTypo(String text) {
        if (text == null || text.length() < 2) {
            return null;
        }
        String out = text;
        for (Map.Entry<String, String> entry : TYPO.entrySet()) {
            if (out.contains(entry.getKey())) {
                out = out.replace(entry.getKey(), entry.getValue());
            }
        }
        return out.equals(text) ? null : out;
    }
}
