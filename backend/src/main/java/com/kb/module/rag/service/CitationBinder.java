package com.kb.module.rag.service;

import com.kb.module.rag.dto.SearchHit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把模型写出的"参考资料"标记统一成片段序号 [n]。
 *
 * <p>模型反复用错格式：[35(一)]（条号+款项）、[第三十五条]、[条一、二]、[附件1]，这些都不匹配
 * CitationParser 的 {@code \[\d+]}，既不会被识别也不会被清除，结果正文有方括号但引用卡为 0。
 *
 * <p>两类处理：
 * <ol>
 *   <li>能解析出条号的（[35(一)]、[第三十五条]）→ 在命中块里找"第X条"，唯一命中则换成该块的序号；</li>
 *   <li>解析不出条号的（[条一、二]、[附件…]）或找不到对应块 → 直接删除标记。</li>
 * </ol>
 *
 * <p>整段一个合法 [n] 都没有时，按"句子与块原文的最长重叠"回填，只在唯一最强命中时挂角标。
 */
public final class CitationBinder {

    private static final Logger log = LoggerFactory.getLogger(CitationBinder.class);

    /** 带条号的非法标记：[35(一)]、[三十五（一）]、[第35条]、[第三十五条]；纯 [35] 是合法片段序号，不在此列 */
    private static final Pattern ARTICLE_CITE = Pattern.compile(
            "\\[(\\d{1,3}|[一二三四五六七八九十百零]{1,5})\\s*[（(][一二三四五六七八九十\\d]{1,4}[)）]]"
                    + "|\\[第?([一二三四五六七八九十百零]{1,5})条[^\\]]{0,12}]");
    /** 无条号但明显不是片段序号的标记：[条一、二]、[附件1]、[附件…] */
    private static final Pattern OTHER_CITE = Pattern.compile("\\[(?:条|附件|附表|见)[^\\]]{0,14}]");
    private static final Pattern GOOD_CITE = Pattern.compile("\\[(\\d{1,3})]");
    /** 模型把片段标签抄进正文：【片段1】、【片段1（八）】、[片段1（八）] */
    private static final Pattern FRAGMENT_TAG = Pattern.compile("[【\\[]片段\\s*\\d+[^】\\]]{0,12}[】\\]]");
    /** 伪角标：[2b①] 这类把原文编号混进片段的写法，只保留数字 */
    private static final Pattern PSEUDO_CITE = Pattern.compile("\\[(\\d{1,3})[^\\]\\d][^\\]]{0,8}]");
    private static final Pattern SENTENCE = Pattern.compile("[^。；！？\\n]{10,}[。；！？]?");

    private CitationBinder() {
    }

    public static String bind(String answer, List<SearchHit> hits) {
        return bind(answer, hits, Map.of(), null);
    }

    public static String bind(String answer, List<SearchHit> hits, Map<Integer, String> evidence) {
        return bind(answer, hits, evidence, null);
    }

    /**
     * @param evidence 模型实际看到的逐字引文（片段序号 → 引文原文）。回填时优先用它定位，
     *                 因为答案里的句子必然与引文高度重合，而 hits 可能已被 Self-RAG 合并截断。
     * @param allowed  本次真正会下发给前端的引用序号；null 表示不限制。回填只会挂这些序号，
     *                 否则挂上去也会被 filterCited 当成"无效角标"删掉，结果是正文无角标、引用卡为 0。
     */
    public static String bind(String answer, List<SearchHit> hits, Map<Integer, String> evidence,
                              java.util.Set<Integer> allowed) {
        if (answer == null || answer.isBlank()) {
            return answer;
        }
        boolean hasEvidence = evidence != null && !evidence.isEmpty();
        if ((hits == null || hits.isEmpty()) && !hasEvidence) {
            return answer;
        }
        String text = FRAGMENT_TAG.matcher(answer).replaceAll("").replaceAll(" {2,}", " ");
        // 先按条号映射（[35(一)] -> [片段号]），再清理剩余的伪角标（[2b①] -> [2]）
        text = normalizeArticleCites(text, hits == null ? List.of() : hits, allowed);
        text = PSEUDO_CITE.matcher(text).replaceAll("[$1]");
        text = OTHER_CITE.matcher(text).replaceAll("")
                .replaceAll("\\s+([。；，、！？])", "$1")
                .replaceAll(" {2,}", " ")
                .trim();
        if (GOOD_CITE.matcher(text).find()) {
            String repaired = repairCites(text, hits, evidence, allowed);
            if (hasAllowedCite(repaired, allowed)) {
                return repaired;
            }
            // 角标全部越界（模型多写了一个没下发给它的序号，如只给 5 块却写 [6]）：
            // 不能就这么返回，否则 filterCited 会把它们当无效角标删掉，结果是答案对、引用卡为 0。
            // 清掉越界角标后走内容回填，按句子与该块的最长重合重新挂。
            text = GOOD_CITE.matcher(repaired).replaceAll("").replaceAll(" {2,}", " ").trim();
        }
        return backfill(text, hits, evidence, allowed);
    }

    private static boolean hasAllowedCite(String text, java.util.Set<Integer> allowed) {
        if (allowed == null || allowed.isEmpty()) {
            return true;
        }
        Matcher matcher = GOOD_CITE.matcher(text);
        while (matcher.find()) {
            if (allowed.contains(Integer.parseInt(matcher.group(1)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 逐句校准引用序号：模型常把 [1] 当成"第一个片段"而不是"内容对应的片段"，
     * 导致卡片指向无关内容（实测问 Scrapy 定义却挂到《爬虫基本原理》）。
     *
     * <p>只处理<b>单角标</b>句子，且只有当该句与另一条引文有 ≥8 字连续重合时才改写——
     * 多角标（[1][2] 表示综合两处）不动，找不到更强匹配的也不动，宁可保留原样。
     */
    private static String repairCites(String text, List<SearchHit> hits, Map<Integer, String> evidence,
                                      java.util.Set<Integer> allowed) {
        // 引文抽取失败（实测 64%）时 evidence 为空，此时退回按块内容校准，
        // 否则既有角标永远不会被纠正
        Matcher matcher = SENTENCE.matcher(text);
        StringBuilder out = new StringBuilder();
        int last = 0;
        int repaired = 0;
        while (matcher.find()) {
            out.append(text, last, matcher.start());
            String sentence = matcher.group();
            Matcher citeMatcher = GOOD_CITE.matcher(sentence);
            List<Integer> cites = new java.util.ArrayList<>();
            while (citeMatcher.find()) {
                cites.add(Integer.parseInt(citeMatcher.group(1)));
            }
            if (cites.size() == 1) {
                int given = cites.get(0);
                int better = bestIndex(sentence, hits, evidence == null ? Map.of() : evidence, allowed);
                if (better > 0 && better != given) {
                    sentence = sentence.replace("[" + given + "]", "[" + better + "]");
                    repaired++;
                } else if (!permitted(given, allowed)) {
                    // 越界又找不到可替换的块：角标本身是错的，留着只会在正文里悬空
                    // （实测写 [20]、卡片只有 1 张），直接摘掉。
                    sentence = sentence.replace("[" + given + "]", "").replaceAll(" {2,}", " ");
                }
            }
            out.append(sentence);
            last = matcher.end();
        }
        out.append(text.substring(last));
        if (repaired > 0) {
            log.info("citation repaired {} sentence(s) to content-matched index", repaired);
        }
        return out.toString();
    }

    /** 公开给输出层：答案与某块的最长公共子串长度，用于判断"这条答案是否真的来自该块" */
    public static int overlapWith(String text, String content) {
        if (text == null || content == null || content.isBlank()) {
            return 0;
        }
        return longestCommon(normalize(text), normalize(content));
    }

    /** 句子与哪条引文重合最多；不足 8 字视为无法判定，返回 -1 */
    private static int evidenceIndex(String sentence, Map<Integer, String> evidence, java.util.Set<Integer> allowed) {
        String s = normalize(sentence);
        if (s.length() < 10) {
            return -1;
        }
        int best = -1;
        int bestScore = 0;
        for (Map.Entry<Integer, String> entry : evidence.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || !permitted(entry.getKey(), allowed)) {
                continue;
            }
            int score = longestCommon(s, normalize(entry.getValue()));
            if (score > bestScore) {
                bestScore = score;
                best = entry.getKey();
            }
        }
        return bestScore >= 8 ? best : -1;
    }

    /** 把 [35(一)] / [第三十五条] 这类换成片段序号；换不到或在 allowed 之外就删掉标记 */
    private static String normalizeArticleCites(String answer, List<SearchHit> hits,
                                                java.util.Set<Integer> allowed) {
        Matcher matcher = ARTICLE_CITE.matcher(answer);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String no = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            int index = resolve(no, hits);
            // 映射到的块若不在本次下发列表里，挂上去也会被 filterCited 当无效角标删掉，
            // 结果是正文零角标 + 零引用卡；这里直接丢弃标记，交给后续回填重新定位。
            if (!permitted(index, allowed)) {
                index = -1;
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(index > 0 ? "[" + index + "]" : ""));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 在所有命中块里找"第X条"，返回第一个包含它的块序号；多个块都含或都不含则视为不可判定 */
    static int resolve(String no, List<SearchHit> hits) {
        if (no == null || no.isBlank()) {
            return -1;
        }
        String arabic = String.valueOf(toInt(no));
        if ("-1".equals(arabic)) {
            return -1;
        }
        String zh = toChinese(toInt(no));
        int found = -1;
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String body = normalize(text(hit));
            if (body.contains("第" + arabic + "条") || (zh != null && body.contains("第" + zh + "条"))) {
                if (found > 0 && found != hit.getIndex()) {
                    return -1;
                }
                found = hit.getIndex();
            }
        }
        return found;
    }

    /** 定位句子来源：先用模型看到的引文（最可靠），再回退到命中块 */
    static int bestIndex(String sentence, List<SearchHit> hits, Map<Integer, String> evidence,
                         java.util.Set<Integer> allowed) {
        String s = normalize(sentence);
        if (s.length() < 10) {
            return -1;
        }
        int best = -1;
        int bestScore = 0;
        if (evidence != null) {
            for (Map.Entry<Integer, String> entry : evidence.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || !permitted(entry.getKey(), allowed)) {
                    continue;
                }
                int score = longestCommon(s, normalize(entry.getValue()));
                if (score > bestScore) {
                    bestScore = score;
                    best = entry.getKey();
                }
            }
        }
        if (bestScore >= 8) {
            return best;
        }
        return bestHit(sentence, hits, allowed);
    }

    private static boolean permitted(Integer index, java.util.Set<Integer> allowed) {
        return index != null && (allowed == null || allowed.isEmpty() || allowed.contains(index));
    }

    /**
     * 返回与句子重合最多的块序号。用<b>最长公共连续子串</b>而非窗口计数：
     * 同一章的多个块都含"宿舍楼"这类零散词，计数会并列；而真正来源的那块能整句对上。
     *
     * <p>阈值只看"连续重合 ≥8 字"，不再要求唯一——同一句话常同时出现在学生手册和宿舍管理办法里，
     * 要求唯一会导致整段挂不上角标。并列时取 hits 顺序靠前（分数更高）的那块。
     */
    static int bestHit(String sentence, List<SearchHit> hits, java.util.Set<Integer> allowed) {
        String s = normalize(sentence);
        if (s.length() < 10) {
            return -1;
        }
        int best = -1;
        int bestScore = 0;
        if (hits == null) {
            return -1;
        }
        for (SearchHit hit : hits) {
            if (!permitted(hit.getIndex(), allowed)) {
                continue;
            }
            int score = longestCommon(s, normalize(text(hit)));
            if (score > bestScore) {
                bestScore = score;
                best = hit.getIndex();
            }
        }
        return bestScore >= 8 ? best : -1;
    }

    static int bestHit(String sentence, List<SearchHit> hits) {
        return bestHit(sentence, hits, null);
    }

    /** 最长公共连续子串长度（滚动数组 DP） */
    static int longestCommon(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int[] prev = new int[b.length() + 1];
        int best = 0;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= b.length(); j++) {
                if (ca == b.charAt(j - 1)) {
                    cur[j] = prev[j - 1] + 1;
                    if (cur[j] > best) {
                        best = cur[j];
                    }
                }
            }
            prev = cur;
        }
        return best;
    }

    /** 整段没有 [n] 时逐句回填：命中唯一来源才挂角标 */
    private static String backfill(String text, List<SearchHit> hits, Map<Integer, String> evidence,
                                   java.util.Set<Integer> allowed) {
        Matcher matcher = SENTENCE.matcher(text);
        StringBuilder sb = new StringBuilder();
        int last = 0;
        int attached = 0;
        while (matcher.find()) {
            sb.append(text, last, matcher.start());
            String sentence = matcher.group();
            String core = sentence.stripTrailing();
            int index = core.length() >= 10 ? bestIndex(core, hits, evidence, allowed) : -1;
            if (index > 0) {
                attach(sb, core, index);
                sb.append(sentence.substring(core.length()));
                attached++;
            } else {
                sb.append(sentence);
            }
            last = matcher.end();
        }
        sb.append(text.substring(last));
        if (attached == 0) {
            log.info("citation backfill skipped: no sentence overlapped any source by 8+ chars, hits={} evidence={}",
                    hits == null ? 0 : hits.size(), evidence == null ? 0 : evidence.size());
        }
        return attached > 0 ? sb.toString() : text;
    }

    private static void attach(StringBuilder sb, String core, int index) {
        char end = core.charAt(core.length() - 1);
        if ("。；！？".indexOf(end) >= 0) {
            sb.append(core, 0, core.length() - 1).append(" [").append(index).append(']').append(end);
        } else {
            sb.append(core).append(" [").append(index).append(']');
        }
    }

    private static String text(SearchHit hit) {
        String context = hit.getContext();
        return context != null && !context.isBlank() ? context : hit.getContent();
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }

    /** 中文数字转 int，仅支持 1~99；无法识别返回 -1 */
    static int toInt(String value) {
        if (value == null || value.isBlank()) {
            return -1;
        }
        if (value.chars().allMatch(Character::isDigit)) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        String digits = "零一二三四五六七八九";
        int ten = value.indexOf('十');
        if (ten < 0) {
            return value.length() == 1 ? digits.indexOf(value.charAt(0)) : -1;
        }
        if (value.length() > 3) {
            return -1;
        }
        int high = ten == 0 ? 1 : digits.indexOf(value.charAt(0));
        int low = ten == value.length() - 1 ? 0 : digits.indexOf(value.charAt(ten + 1));
        return high < 0 || low < 0 ? -1 : high * 10 + low;
    }

    /** int 转中文数字，1~99；转不出返回 null */
    static String toChinese(int value) {
        if (value < 1 || value > 99) {
            return null;
        }
        String digits = "零一二三四五六七八九";
        if (value < 10) {
            return String.valueOf(digits.charAt(value));
        }
        int high = value / 10;
        int low = value % 10;
        String prefix = high == 1 ? "" : String.valueOf(digits.charAt(high));
        return low == 0 ? prefix + "十" : prefix + "十" + digits.charAt(low);
    }
}
