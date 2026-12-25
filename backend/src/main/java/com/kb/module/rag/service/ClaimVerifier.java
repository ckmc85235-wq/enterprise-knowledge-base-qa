package com.kb.module.rag.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.module.rag.client.LlmClient;
import com.kb.module.rag.dto.SearchHit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Component
public class ClaimVerifier {

    record Verdict(String verdict, int evidence, String quote) {
    }

    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3})]");
    private static final Pattern SENTENCE = Pattern.compile("(?<=[。！？!?；;\n])");

    /** 关于资料范围的元陈述，不是事实断言：判官反复把它们判成 not_mentioned */
    private static final Pattern NEGATIVE_CONCLUSION = Pattern.compile(
            "((资料|原文|手册|条款|规定|制度)[^，。]{0,8}(未|没有|无)[^，。]{0,10}(规定|明确|允许|授权|列出|列举|载明|涉及))"
                    + "|(未(把|将)[^，。]{0,10}(列为|列入|规定为))");
    private static final Pattern CONCLUDE = Pattern.compile(
            "(影响|不具备|不得|不能|可以|应当|须|必须|只能|一律|取消|恢复|视为|享受|不予|不再|有权|禁止|构成|属于"
                    + "|中止|记入|否决|丧失|取消资格|不得参与|可予|给予|开除|退学|记过|警告)");
    private static final Pattern STAFF_TERM = Pattern.compile("(招生工作人员|工作人员|教职工|教师|考官|招生考试机构)");
    private static final Pattern CANDIDATE_TERM = Pattern.compile("考生");
    private static final Pattern POLARITY = Pattern.compile(
            "(不得|不能|不具备|丧失|取消|禁止|不予|不再|无权|开除|退学|影响)");
    private static final Pattern CONTRAPOSITIVE = Pattern.compile("(未解除|尚未解除|处分期内|处分期间|未满期限)");
    private static final Pattern POST_RELEASE = Pattern.compile("解除处分?后");
    /** 归类断言："X 属于/归为/划为 Y"。"是"语义过宽不纳入，避免误伤定义句。 */
    private static final Pattern CLASSIFY_CLAIM = Pattern.compile(
            "(?<![\\u4e00-\\u9fa5A-Za-z0-9])([\\u4e00-\\u9fa5A-Za-z0-9]{2,12}?)(?:则|都|均|也)?(?:归属于|归为|归入|划为|属于)"
                    + "([\\u4e00-\\u9fa5A-Za-z0-9]{2,16})");
    private static final int MAX_SENTENCES = 8;
    /**
     * 必须 >= PromptBuilder 给模型看的长度（1200），否则判官看到的原文比模型少，
     * 模型引用后半段的内容会被误判为「未提及」——实测 Scrapy 五大模块整段被删。
     */
    private static final int CLAUSE_CLIP = 1200;

    private static final String SYSTEM_PROMPT = """
            你是事实校验器。逐句判断"句子"能否由【条款】直接推出，只认条款明确写出的内容：
            同义改写算支持；反向推断、常识补充、跨条款类比、把"解除后不受影响"推成"未解除期间受影响"一律不算。
            归类断言从严：句子将某事物归入某类别（属于/归为/划为），而条款把该事物列在另一个类别名下、或条款中找不到该归类时，一律 not_mentioned 或 contradicted。
            先判断句子是否在**回答用户问题**：只陈述同主题条款、却没有触及问题所问的对象或后果的，一律 not_mentioned。
            以下三类不算"没触及问题"，按内容正常判：
            （1）否定式结论："资料未规定 X""该规定未允许 Y""未把 X 列为处分种类"——这是关于资料范围的陈述，X/Y 是问题所问对象时判 entailed，不要因为句中没有出现对象名就判 not_mentioned；
            （2）不承载事实的引导语（"不一定开除，视情节严重程度而定：""要点如下："）不单独判 not_mentioned；
            （3）列举项与本条上文的总结句同源时（如先写"作弊可开除"再列五种情形），列举项按 entailed 处理。
            判定口诀：句中出现的对象（人/物/事/后果）与问题所问的对象，必须在同一条款里**同一句话**中出现过；分散在两条不同条款里的两个对象，不得组合成结论。
            典型反例：问"处分影响入党吗"，条款只写"社团负责人受处分须辞职"，句子答"隐含对政治表现的要求"——判 not_mentioned，因为条款没有讲处分与入党的关系。
            verdict 只能取 entailed / not_mentioned / contradicted。
            entailed 时必须给出唯一证据条款号，并摘录该条款里**能直接推出句子结论**的连续原文（quote，10~60 字）。
            quote 必须能在条款中逐字找到；找不到、或只是主题相关但没写出结论，一律判 not_mentioned。
            典型反例：原文"解除处分后不再受影响"不能推出"未解除期间受影响"；原文"推免应公开公平公正"不能推出"处分者不得保研"；原文把螺旋模型列在"惯用过程模型"名下，不能推出"螺旋模型属于演化过程流"。
            不含事实断言的过渡句（如"综上""因此"）给 entailed、evidence 0、quote 空。
            只输出 JSON 数组，不要解释、不要代码块：
            [{"id":1,"verdict":"entailed","evidence":2,"quote":"原文片段"},{"id":2,"verdict":"not_mentioned","evidence":0,"quote":""}]""";

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${kb.rag.claim-verify-enabled:true}")
    private boolean enabled = true;

    @Value("${kb.rag.claim-model:qwen-flash}")
    private String model = "qwen-flash";

    @Value("${kb.rag.claim-timeout-ms:2000}")
    private int timeoutMs = 2000;

    /** false 时只记录 would-drop 日志、不真正删句，用于评估判官变严后的误删率 */
    @Value("${kb.rag.claim-drop-enabled:true}")
    private boolean dropEnabled = true;

    public ClaimVerifier(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    /** 句子与任一命中块的最长连续重合字数 */
    private static int overlapAnyHit(String sentence, List<SearchHit> hits) {
        int best = 0;
        for (SearchHit hit : hits) {
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            if (text == null || text.isBlank()) {
                continue;
            }
            int score = CitationBinder.overlapWith(sentence, text);
            if (score > best) {
                best = score;
            }
        }
        return best;
    }

    public String verify(String answer, List<SearchHit> hits) {
        return verify(answer, hits, null);
    }

    public String verify(String answer, List<SearchHit> hits, String question) {
        if (!enabled || !llmClient.available() || answer == null || answer.isBlank()
                || hits == null || hits.isEmpty() || answer.length() < 20) {
            return answer;
        }
        List<String> sentences = new ArrayList<>();
        for (String sentence : SENTENCE.split(answer, -1)) {
            sentences.add(sentence);
        }
        Map<Integer, String> clauses = new HashMap<>();
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            clauses.put(hit.getIndex(), normalize(PromptBuilder.clip(text, CLAUSE_CLIP)));
        }
        List<Integer> targets = new ArrayList<>();
        Set<Integer> localDropped = new LinkedHashSet<>();
        for (int i = 0; i < sentences.size() && targets.size() < MAX_SENTENCES; i++) {
            String sentence = sentences.get(i);
            if (sentence.trim().length() >= 8) {
                // 本地确定性归类校验：资料明确把条目列在其它分类名下时，无需等 LLM（qwen-flash 超时会静默跳过审计）
                if (classificationContradiction(sentence, clauses)) {
                    localDropped.add(i);
                    log.info("claim classify-drop: {}", sentence.trim());
                    continue;
                }
                // 确定性放行：判官对这两类长期误判（同一条规则时灵时不灵），不送审
                if (NEGATIVE_CONCLUSION.matcher(sentence).find() || overlapAnyHit(sentence, hits) >= 10) {
                    continue;
                }
                targets.add(i);
            }
        }
        if (targets.isEmpty()) {
            if (localDropped.isEmpty()) {
                return answer;
            }
            StringBuilder onlyDropped = new StringBuilder(answer.length());
            for (int i = 0; i < sentences.size(); i++) {
                if (localDropped.contains(i)) {
                    continue;
                }
                onlyDropped.append(sentences.get(i));
            }
            String droppedOnly = onlyDropped.toString().trim();
            return droppedOnly.isEmpty()
                    ? "根据当前知识库文档，未查阅到关于该情况的具体规定。" : renumber(droppedOnly);
        }
        String reply = llmClient.complete(model, List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt(sentences, targets, hits, question))),
                Duration.ofMillis(timeoutMs), 400, 0.0, 0.9);
        Map<Integer, Verdict> verdicts = parse(reply);
        if (verdicts.isEmpty()) {
            log.warn("claim verify skipped, unparsable reply");
            return answer;
        }
        StringBuilder out = new StringBuilder(answer.length());
        int dropped = localDropped.size();
        for (int i = 0; i < sentences.size(); i++) {
            String sentence = sentences.get(i);
            if (localDropped.contains(i)) {
                continue;
            }
            int id = targets.indexOf(i);
            Verdict verdict = id < 0 ? null : verdicts.get(id + 1);
            if (verdict == null) {
                out.append(sentence);
                continue;
            }
            if ("entailed".equals(verdict.verdict())) {
                if (verdict.evidence() > 0) {
                    Integer evidence = verifyQuote(sentence, verdict, clauses);
                    if (evidence != null) {
                        out.append(pin(sentence, evidence));
                        continue;
                    }
                    // quote 是模型自己摘的，摘错（只摘两字、跨句拼接）很常见，不能据此判句子不成立。
                    // 句子与所引条款有 10 字以上连续原文重合，就按 entailed 处理。
                    String clause = clauses.get(verdict.evidence());
                    if (clause != null && CitationBinder.overlapWith(sentence, clause) >= 10) {
                        out.append(pin(sentence, verdict.evidence()));
                        continue;
                    }
                    if (!dropEnabled) {
                        log.info("claim would-drop quote-mismatch: {} | evidence={} quote={}",
                                sentence.trim(), verdict.evidence(), verdict.quote());
                        out.append(sentence);
                        continue;
                    }
                    dropped++;
                    log.info("claim quote mismatch: {} | evidence={} quote={}",
                            sentence.trim(), verdict.evidence(), verdict.quote());
                    continue;
                }
            }
            if (!dropEnabled) {
                // 带上问题：否则回溯"这句到底该不该删"要拿时间戳去 join 数据库
                log.info("claim would-drop {}: {} | q={}", verdict.verdict(), sentence.trim(),
                        question == null ? "" : PromptBuilder.clip(question, 40));
                out.append(sentence);
                continue;
            }
            dropped++;
            log.info("claim {}: {}", verdict.verdict(), sentence.trim());
        }
        String result = out.toString().trim();
        if (dropped > 0) {
            result = renumber(result);
            int visible = result.replaceAll("[\\p{P}\\s]", "").length();
            if (!result.isEmpty() && visible < 6 && answer.trim().length() > result.length()) {
                log.info("claim verify keep original: filtered result too short");
                return answer;
            }
            log.info("claim verify dropped {} sentence(s)", dropped);
        }
        return result.isEmpty() ? "根据当前知识库文档，未查阅到关于该情况的具体规定。" : result;
    }

    private static String userPrompt(List<String> sentences, List<Integer> targets, List<SearchHit> hits,
                                     String question) {
        StringBuilder sb = new StringBuilder();
        if (question != null && !question.isBlank()) {
            sb.append("用户问题：").append(question.trim()).append("\n\n");
        }
        sb.append("句子列表：\n");
        for (int i = 0; i < targets.size(); i++) {
            sb.append(i + 1).append(". ").append(sentences.get(targets.get(i)).trim()).append('\n');
        }
        sb.append("\n条款列表：\n");
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            sb.append('[').append(hit.getIndex()).append("] ")
                    .append(PromptBuilder.clip(text, CLAUSE_CLIP)).append('\n');
        }
        return sb.toString();
    }

    static boolean quoteValid(String sentence, Verdict verdict, Map<Integer, String> clauses) {
        return verifyQuote(sentence, verdict, clauses) != null;
    }

    static Integer verifyQuote(String sentence, Verdict verdict, Map<Integer, String> clauses) {
        String quote = normalize(verdict.quote());
        if (quote.length() < 6) {
            return null;
        }
        List<Integer> matches = new ArrayList<>();
        for (Map.Entry<Integer, String> entry : clauses.entrySet()) {
            if (entry.getValue().contains(quote)) {
                matches.add(entry.getKey());
            }
        }
        if (matches.isEmpty()) {
            return null;
        }
        if (matches.contains(verdict.evidence())) {
            matches.remove(Integer.valueOf(verdict.evidence()));
            matches.add(0, verdict.evidence());
        }
        for (Integer index : matches) {
            if (validAgainst(sentence, quote, clauses.get(index))) {
                return index;
            }
        }
        return null;
    }

    private static boolean validAgainst(String sentence, String quote, String clause) {
        if (clause == null) {
            return false;
        }
        if (POLARITY.matcher(sentence).find() && !POLARITY.matcher(quote).find()) {
            return false;
        }
        if (sentence.contains("学生")) {
            if (STAFF_TERM.matcher(clause).find() && !clause.contains("学生")) {
                return false;
            }
            if (CANDIDATE_TERM.matcher(clause).find() && !clause.contains("学生")) {
                return false;
            }
        }
        return !(CONTRAPOSITIVE.matcher(sentence).find() && POST_RELEASE.matcher(quote).find());
    }

    /** 逐字匹配前先剥掉 Markdown 与列表符号：模型复述引文时会把答案里的 **粗体**、"- " 一起抄进来 */
    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("**", "")
                .replace("__", "")
                .replaceAll("(?m)^[\\s]*[-*•·]\\s+", "")
                .replaceAll("\\[\\d+]", "")
                .replaceAll("[\\s\\u00A0\\u3000]+", "");
    }

    private static String renumber(String text) {
        Matcher matcher = Pattern.compile("(?m)^(\\s*)(\\d{1,2})[.、]").matcher(text);
        StringBuffer sb = new StringBuffer(text.length());
        int number = 1;
        while (matcher.find()) {
            String suffix = matcher.group(0).endsWith("、") ? "、" : ".";
            matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(1) + number + suffix));
            number++;
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 本地确定性归类校验：资料以“分类名：条目列表”给出归属，而断言把条目归入其它类别 → 直接判矛盾，不走 LLM */
    static boolean classificationContradiction(String sentence, Map<Integer, String> clauses) {
        if (sentence == null || sentence.isBlank() || clauses == null || clauses.isEmpty()) {
            return false;
        }
        Matcher claim = CLASSIFY_CLAIM.matcher(sentence);
        while (claim.find()) {
            String subject = claim.group(1);
            String category = claim.group(2);
            if (subject.length() < 2 || category.length() < 2) {
                continue;
            }
            for (String clause : clauses.values()) {
                if (!containsTerm(clause, subject)) {
                    continue;
                }
                Set<String> headers = headersOf(clause, subject);
                if (headers.isEmpty()) {
                    continue;
                }
                boolean supports = false;
                for (String header : headers) {
                    if (header.equals(category) || header.contains(category) || category.contains(header)) {
                        supports = true;
                        break;
                    }
                }
                if (!supports) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean containsTerm(String clause, String subject) {
        if (clause == null || clause.isBlank()) {
            return false;
        }
        return Pattern.compile("(?<![\\u4e00-\\u9fa5A-Za-z0-9])"
                + Pattern.quote(subject) + "(?![\\u4e00-\\u9fa5A-Za-z0-9])").matcher(clause).find();
    }

    /** 条款里 subject 出现处的所属分类头：同一行内 subject 之前最近的“：”左侧内容（去掉序号/# 标记） */
    static Set<String> headersOf(String clause, String subject) {
        Set<String> headers = new LinkedHashSet<>();
        if (clause == null || clause.isBlank()) {
            return headers;
        }
        Pattern subjectInLine = Pattern.compile("(?<![\\u4e00-\\u9fa5A-Za-z0-9])"
                + Pattern.quote(subject) + "(?![\\u4e00-\\u9fa5A-Za-z0-9])");
        for (String line : clause.split("\\n", -1)) {
            Matcher m = subjectInLine.matcher(line);
            if (!m.find()) {
                continue;
            }
            int colon = line.indexOf('：');
            if (colon < 0) {
                colon = line.indexOf(':');
            }
            if (colon < 0 || colon > m.start()) {
                continue;
            }
            String header = line.substring(0, colon)
                    .replaceFirst("^#{1,6}\\s*", "")
                    .replaceFirst("^[0-9０-９]{1,3}\\s*[.、)）]\\s*", "")
                    .trim();
            if (header.length() >= 2 && header.length() <= 20) {
                headers.add(header);
            }
        }
        return headers;
    }

    static String pin(String sentence, int evidence) {
        Matcher m = MARKER.matcher(sentence);
        if (!m.find()) {
            String text = sentence.stripTrailing();
            int cut = text.length();
            while (cut > 0 && "。！？；;".indexOf(text.charAt(cut - 1)) >= 0) {
                cut--;
            }
            return text.substring(0, cut) + "[" + evidence + "]" + text.substring(cut);
        }
        // 首个角标改写为统一证据号，其后同句角标全部移除（改写后只会产生 [1][1] 这类重复）
        String head = sentence.substring(0, m.start());
        String rest = sentence.substring(m.end()).replaceAll("\\[\\d{1,3}]", "");
        return head + "[" + evidence + "]" + rest;
    }

    static Map<Integer, Verdict> parse(String raw) {
        Map<Integer, Verdict> result = new HashMap<>();
        if (raw == null || raw.isBlank()) {
            return result;
        }
        int start = raw.indexOf('[');
        int end = raw.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return result;
        }
        try {
            JsonNode array = new ObjectMapper().readTree(raw.substring(start, end + 1));
            for (JsonNode node : array) {
                int id = node.path("id").asInt(0);
                String verdict = node.path("verdict").asText("").trim().toLowerCase();
                int evidence = node.path("evidence").asInt(0);
                String quote = node.path("quote").asText("").trim();
                if (id <= 0 || verdict.isEmpty()) {
                    continue;
                }
                result.put(id, new Verdict(verdict, evidence, quote));
            }
        } catch (Exception e) {
            return result;
        }
        return result;
    }
}
