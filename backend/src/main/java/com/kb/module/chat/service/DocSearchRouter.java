package com.kb.module.chat.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 文档目录检索路由（前置意图识别）。
 *
 * 解决的问题：用户问"知识库里有没有说要学 C 的文档"，本质是在查文档目录，
 * 走向量检索只能命中零散分块，重排分数低会被 CRAG 判成"未涵盖"。
 * 这里把这类问句识别出来，交给 ChatService 直接查 kb_document。
 *
 * 判定条件必须同时满足：
 * 1) 出现文档类名词（文档/文件/资料/目录/材料）—— 唯一入口，缺了它一律不是目录检索；
 * 2) 出现列举或存在性询问（列出/有哪些/有没有…）；
 * 3) 不是"文档里有没有规定 XX"这种名词在前、动词在后的内容型问句；
 * 4) 抽出的关键词必须像文件名/主题词，口语整句（含人称、情态、疑问助词）一律判不合格。
 *
 * 反例（历史事故）：问"我可以在学习开车吗"被当成"找《我可以在学习开车》这份文件"，
 * 就是因为曾经存在一条"短句无谓词 → 目录"的形态捷径，绕过了第 1 条。
 */
public final class DocSearchRouter {

    /** 问句里必须出现文档类名词，否则不是目录检索。这是目录意图的唯一强信号，不可绕过 */
    private static final Pattern DOC_NOUN = Pattern.compile("(文档|文件|资料|目录|材料)");

    /** 列举/数量类说法 */
    private static final Pattern DOC_LIST_ASK = Pattern.compile(
            "(列出|罗列|列举|清单|目录|列表|有哪些|哪些|多少个|多少篇|多少份|几篇|几份|什么文档|什么文件)");

    /** 存在性询问 */
    private static final Pattern DOC_EXIST_ASK = Pattern.compile("(有没有|是否有|有无|存在)");

    /**
     * 内容型问句："文档里有没有规定 XX" —— 名词在前、动词在后，问的是正文内容，
     * 不能走目录检索，必须交回 RAG。与"有没有关于 XX 的文档"（名词在后）严格区分。
     */
    private static final Pattern DOC_CONTENT_ASK = Pattern.compile(
            "(文档|文件|资料|材料)(里面|里|中|当中)?.{0,2}(有没有|是否有|有无).{0,6}"
                    + "(规定|提到|说明|写明|写了|要求|描述|介绍|解释|怎么|如何|为什么)");

    /** 超过这个长度基本是完整问句，不按目录检索处理，避免误伤内容提问 */
    private static final int MAX_LENGTH = 40;

    /** 提取关键词时要剥掉的口语外壳，长词在前，避免"知识库"先把"知识库里"拆坏 */
    private static final String[] STOP_WORDS = {
            "当前的知识库", "当前知识库", "这个知识库", "那个知识库", "咱们知识库",
            "知识库里面", "知识库中", "知识库里", "知识库",
            "里面有没有", "里有没有", "中有没有", "有没有", "是否有", "有无", "是不是",
            "里面", "当中", "之中", "中间",
            "列出", "罗列", "列举", "清单", "列表", "目录", "都有哪些", "有哪些",
            "关于", "相关", "有关", "包含", "含有", "涉及", "提到", "说到",
            "所有", "全部", "一共", "总共", "都有",
            "哪些", "什么", "多少", "几个", "几篇", "几份", "几条",
            "请问", "帮我", "帮忙", "麻烦", "查一下", "找一下", "看一下", "看看", "一下",
            "现在", "目前", "当前", "这个", "那个", "这些", "那些",
            "文档", "文件", "资料", "材料", "名字", "名称", "标题",
    };

    private static final Pattern YEAR_TOKEN = Pattern.compile("\\d{4}年");

    /** 词元开头的连接词（和合同 / 与采购 / 及附件） */
    private static final String CONNECTOR_PREFIX = "和与及跟同";

    /** 单独成词时没有检索意义 */
    private static final Set<String> FILLER_TOKENS = Set.of("有", "是", "在", "和", "与", "及", "跟", "都", "也", "就", "还");

    /**
     * 口语化特征：人称代词、情态动词、疑问助词。
     * 出现在"检索词"里就说明它是人话问句，不是文件名 —— 拿它去 like 标题必然零命中。
     */
    private static final Pattern SPOKEN = Pattern.compile(
            "(我们|你们|他们|我|你|他|她|它|咱|俺|自己)"
                    + "|(可以|能不能|可不可以|会不会|要不要|该不该|行不行|允不允许|允许|准不准|需要不需要)"
                    + "|(怎么办|怎么|为什么|如何|吗|呢|吧|啊|呀|嘛|的话)");

    /** 合格的文件名/主题词长度上限，超过基本是整句 */
    private static final int KEYWORD_MAX = 16;

    private DocSearchRouter() {
    }

    /** 问句是否带了文档类名词；目录意图的硬门禁，任何来源的判定都必须先过这一关 */
    public static boolean hasDocNoun(String question) {
        return question != null && DOC_NOUN.matcher(question).find();
    }

    /**
     * 检索词是否像"文件名/主题词"。
     * 空串合法（用户就是要看全部文档）；空串以外不允许出现人称、情态、疑问助词，也不允许过长。
     */
    public static boolean isUsableKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return true;
        }
        String k = keyword.trim();
        if (k.length() > KEYWORD_MAX) {
            return false;
        }
        return !SPOKEN.matcher(k).find();
    }

    /** 是否"文档目录检索"意图 */
    public static boolean isDocumentSearchIntent(String question) {
        if (question == null) {
            return false;
        }
        String q = question.trim();
        if (q.isEmpty() || q.length() > MAX_LENGTH) {
            return false;
        }
        if (!DOC_NOUN.matcher(q).find()) {
            return false;
        }
        boolean listAsk = DOC_LIST_ASK.matcher(q).find();
        boolean existAsk = DOC_EXIST_ASK.matcher(q).find();
        if (!listAsk && !existAsk) {
            return false;
        }
        if (DOC_CONTENT_ASK.matcher(q).find()) {
            return false;
        }
        // 兜底：抽出的是"我可以在学习开车"这种口语整句，就不是在问文件名，交回 RAG
        return isUsableKeyword(extractKeyword(q));
    }

    /**
     * 剥掉口语外壳，留下可用于 like 的关键词。
     * 返回空串表示用户就是想看全部文档（"列出所有文档"）。
     */
    public static String extractKeyword(String question) {
        if (question == null) {
            return "";
        }
        String s = question.replaceAll("(有什么用|有啥用|有用吗|干什么|干嘛)[？?]?$", "");
        for (String word : STOP_WORDS) {
            s = s.replace(word, " ");
        }
        s = s.replaceAll("[\\p{Punct}&&[^+#]]|[，。？！、；：“”‘’（）《》【】…—·\\s]+", " ").trim();
        s = s.replaceAll("^[的了呢吗呀啊吧嘛那这]+", "")
                .replaceAll("[的了呢吗呀啊吧嘛]+$", "")
                .trim();
        s = s.replaceAll("^[有是](?=[A-Za-z0-9])", "");
        s = s.replaceAll("^(需要|想要|想|要|应该|该|打算|准备)?(学习|学(?=[A-Za-z0-9#+]))", "");
        if (s.isEmpty()) {
            return "";
        }
        List<String> kept = new ArrayList<>();
        for (String token : s.split("\\s+")) {
            String t = trimConnector(token);
            if (!t.isEmpty()) {
                kept.add(t);
            }
        }
        if (kept.size() > 1) {
            // 只剩虚词时说明没有实际检索词，按“看全部文档”处理
            kept.removeIf(t -> FILLER_TOKENS.contains(t));
        }
        return String.join(" ", kept);
    }

    /** 去掉“和合同”里的连接词：仅当剩余部分仍是 2 字以上时剥离，避免把“和解”削成“解” */
    private static String trimConnector(String token) {
        if (token.length() >= 3 && CONNECTOR_PREFIX.indexOf(token.charAt(0)) >= 0) {
            return token.substring(1);
        }
        // “2025年”退成年份数字：既能命中“2025年度预算”，也能命中“2025 年度预算”
        if (YEAR_TOKEN.matcher(token).matches()) {
            return token.substring(0, 4);
        }
        return token;
    }
}
