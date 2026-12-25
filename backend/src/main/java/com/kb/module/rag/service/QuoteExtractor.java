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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Slf4j
@Component
public class QuoteExtractor {

    public record Quote(int chunk, String text) {
    }

    private static final int CLAUSE_CLIP = 500;
    private static final int MAX_QUOTES = 5;

    /** 问句在问具体数值或要求枚举清单：这类问题只摘一条就会漏答 */
    private static final Pattern NUMERIC_ASK = Pattern.compile(
            "(多少|多久|多长时间|几个月|几天|几年|几次|比例|百分|金额|标准|几项"
                    + "|条件|要求|材料|流程|步骤|情形|情形有|哪些)");
    /** 正文里的数值表达 */
    private static final Pattern NUMERIC_VALUE = Pattern.compile(
            "\\d+(?:\\.\\d+)?\\s*(?:个工作日|个月|月|日|天|年|%|％|元|万元|万|次|倍|级)");
    private static final Pattern SENTENCE = Pattern.compile("[^。；！？\\n]{8,160}(?:[。；！？])");

    private static final String SYSTEM_PROMPT = """
            你是引文抽取器。从【条款】中逐字摘录与问题主题相关的原文，输出 JSON：
            {"quotes":[{"chunk":1,"text":"原文连续片段"}]}
            规则：text 必须逐字复制，不得改写、不得拼接；每条 10~120 字；最多 5 条；
            优先摘录能直接回答问题的原文；若没有直接回答的句子，凡是涉及该主题的规定、条件、程序、例外、罚则都要摘录，
            因为这些原文是后续回答的唯一依据，漏摘会导致无法作答；
            问题涉及多个款项、条件或步骤时，逐项摘录，不要只摘第一条；
            问题涉及时间、期限、金额、比例、等级、次数等具体数值时，所有包含对应数值的原文都要摘录——
            例如问"多久能申请解除"，既要摘"到期前 15 日内申请"，也要摘"处分期限一般为 9 个月/12 个月"，
            不要只挑措辞最接近问题的那一条；
            只有当【条款】与该问题完全无关时才输出 {"quotes":[]}。
            只输出 JSON，不要解释。""";

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${kb.rag.quote-first-enabled:true}")
    private boolean enabled = true;

    @Value("${kb.rag.quote-model:qwen-flash}")
    private String model = "qwen-flash";

    @Value("${kb.rag.quote-timeout-ms:1800}")
    private int timeoutMs = 1800;

    public QuoteExtractor(LlmClient llmClient) {
        this.llmClient = llmClient;
    }

    public boolean enabled() {
        return enabled;
    }

    public List<Quote> extract(String question, List<SearchHit> hits) {
        if (!enabled || !llmClient.available() || question == null || hits == null || hits.isEmpty()) {
            return null;
        }
        StringBuilder clauses = new StringBuilder();
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            clauses.append('[').append(hit.getIndex()).append("] ")
                    .append(PromptBuilder.clip(text, CLAUSE_CLIP)).append('\n');
        }
        String reply = llmClient.complete(model, List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", "问题：" + question + "\n条款：\n" + clauses)),
                Duration.ofMillis(timeoutMs), 250, 0.0, 0.9);
        List<Quote> parsed = parse(reply);
        if (parsed == null) {
            log.warn("quote extraction skipped, unparsable reply");
            return null;
        }
        if (parsed.isEmpty()) {
            com.kb.common.util.Metrics.quoteEmpty();
            return List.of();
        }
        List<Quote> verified = verify(parsed, hits);
        if (verified.isEmpty()) {
            log.warn("quote extraction returned no verbatim match, fallback");
            return null;
        }
        return augmentNumeric(question, hits, verified);
    }

    /**
     * 数值型问句的确定性兜底：命中块里所有含数值的原文句一并作为引文。
     * 模型倾向只摘"最像问题"的一条，问"多少钱"时会给补助金却漏掉津贴比例，靠这条补齐。
     */
    /** 问句在问哪个维度：决定补哪类数值。问"多久"时"10 个工作日"是流程时长，不是处分期限 */
    private static final Pattern DURATION_ASK = Pattern.compile("(多久|多长时间|几个月|几年|期限|时限|有效期)");
    private static final Pattern MONEY_ASK = Pattern.compile("(多少钱|金额|多少元|费用|补助|奖励标准)");
    private static final Pattern DURATION_VALUE = Pattern.compile("\\d+\\s*个?月|\\d+\\s*年");
    /** 金额维度要包含比例与月数：「27 个月本人工资」「90%」都是钱的不同表达 */
    private static final Pattern MONEY_VALUE = Pattern.compile("\\d+\\s*(?:元|万元|万|%|％|个月|月)");

    static List<Quote> augmentNumeric(String question, List<SearchHit> hits, List<Quote> quotes) {
        if (question == null || !NUMERIC_ASK.matcher(question).find() || quotes.size() >= MAX_QUOTES + 2) {
            return quotes;
        }
        // 维度不同就不补：问期限时把"10 个工作日"补进去，只会让模型答错维度
        Pattern prefer = DURATION_ASK.matcher(question).find() ? DURATION_VALUE
                : MONEY_ASK.matcher(question).find() ? MONEY_VALUE : null;
        List<Quote> out = new ArrayList<>(quotes);
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String content = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            if (content == null) {
                continue;
            }
            var matcher = SENTENCE.matcher(content);
            while (matcher.find()) {
                if (out.size() >= MAX_QUOTES + 2) {
                    return out;
                }
                String sentence = matcher.group().trim();
                if (!NUMERIC_VALUE.matcher(sentence).find() || covered(out, sentence)) {
                    continue;
                }
                if (prefer != null && !prefer.matcher(sentence).find()) {
                    continue;
                }
                out.add(new Quote(hit.getIndex(), sentence));
            }
        }
        return out;
    }

    private static boolean covered(List<Quote> quotes, String sentence) {
        for (Quote quote : quotes) {
            if (quote.text().contains(sentence) || sentence.contains(quote.text())) {
                return true;
            }
        }
        return false;
    }

    static List<Quote> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = new ObjectMapper().readTree(raw.substring(start, end + 1));
            JsonNode quotes = node.path("quotes");
            if (!quotes.isArray()) {
                return null;
            }
            List<Quote> result = new ArrayList<>();
            for (JsonNode item : quotes) {
                int chunk = item.path("chunk").asInt(0);
                String text = item.path("text").asText("").trim();
                if (chunk > 0 && !text.isBlank()) {
                    result.add(new Quote(chunk, text));
                }
            }
            return result;
        } catch (Exception e) {
            return null;
        }
    }

    static List<Quote> verify(List<Quote> quotes, List<SearchHit> hits) {
        Map<Integer, String> texts = new java.util.HashMap<>();
        for (SearchHit hit : hits) {
            if (hit.getIndex() == null) {
                continue;
            }
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            texts.put(hit.getIndex(), normalize(text));
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        List<Quote> result = new ArrayList<>();
        for (Quote quote : quotes) {
            String clause = texts.get(quote.chunk());
            if (clause == null) {
                continue;
            }
            String text = normalize(quote.text());
            if (!clause.contains(text)) {
                // 模型给的往往不是逐字原文（改字、跨句拼接、夹省略号），直接丢弃会让卡片退化成整块。
                // 取二者的最长公共子串当引文：连续 12 字以上才认（"严禁在宿舍楼内饲养宠物"正好 12 字，20 会把它挡掉）。
                text = longestCommon(clause, text);
                if (text.length() < 12) {
                    continue;
                }
            }
            if (text.length() < 8 || text.length() > 200) {
                continue;
            }
            if (!seen.add(text)) {
                continue;
            }
            result.add(new Quote(quote.chunk(), text.trim()));
            if (result.size() >= MAX_QUOTES) {
                break;
            }
        }
        return result;
    }

    /** 最长公共连续子串（引文兜底用） */
    private static String longestCommon(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return "";
        }
        int[] prev = new int[b.length() + 1];
        int bestLen = 0;
        int bestEnd = 0;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            for (int j = 1; j <= b.length(); j++) {
                if (a.charAt(i - 1) == b.charAt(j - 1)) {
                    cur[j] = prev[j - 1] + 1;
                    if (cur[j] > bestLen) {
                        bestLen = cur[j];
                        bestEnd = i;
                    }
                }
            }
            prev = cur;
        }
        return a.substring(bestEnd - bestLen, bestEnd);
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("[\\s\\u00A0\\u3000]+", "");
    }
}
