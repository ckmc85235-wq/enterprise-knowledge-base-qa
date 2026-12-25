package com.kb.module.rag.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.module.rag.client.LlmClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Slf4j
@Component
public class QueryPlanner {

    public record Plan(List<String> queries, String hyde) {
    }

    private static final String CACHE_PREFIX = "kb:plan:";
    private static final int MAX_TOKENS = 320;
    private static final int HYDE_MAX = 200;
    private static final Pattern ANAPHORA = Pattern.compile(
            "(那|这个|那个|它|上面|刚才|还有|继续|再|详细|展开|第[一二三四五六七八九\\d]+点)");

    private static final String SYSTEM_PROMPT = """
            你是检索规划器。根据对话历史理解最新问题，输出一行 JSON：
            {"queries":["主查询","同义角度","上位概念"],"hyde":"假设条文"}
            queries 给 3 条、每条 6~40 字：第 1 条补全省略与指代；后两条换措辞或换成文档里更可能出现的上位词。
            hyde 只在问题涉及制度、流程、条件、禁止性规定时填写：用文档原文的口吻写 40~120 字的假设条款，
            必须包含问题里的关键实体；其他问题给空字符串。不要解释，不要代码块。""";

    private final LlmClient llmClient;
    private final StringRedisTemplate redis;
    private final ObjectMapper json = new ObjectMapper();

    @Value("${kb.rag.planner-model:qwen-flash}")
    private String model = "qwen-flash";

    public QueryPlanner(LlmClient llmClient, StringRedisTemplate redis) {
        this.llmClient = llmClient;
        this.redis = redis;
    }

    public Plan plan(String kbName, String question, String historyText, boolean enabled, int timeoutMs) {
        if (!enabled || question == null || question.isBlank()) {
            return new Plan(List.of(question), null);
        }
        boolean cacheable = cacheable(question);
        String key = cacheKey(kbName, question);
        if (cacheable) {
            Plan cached = read(key);
            if (cached != null) {
                return cached;
            }
        }
        String user = historyText == null || historyText.isBlank()
                ? "最新问题：" + question
                : "历史：\n" + historyText + "\n最新问题：" + question;
        String reply = llmClient.complete(model, List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", user)), Duration.ofMillis(timeoutMs), MAX_TOKENS, 0.0, 0.9);
        Plan plan = parse(reply, question);
        if (plan == null) {
            log.warn("planner fallback, question={}", PromptBuilder.clip(question, 40));
            return new Plan(List.of(question), null);
        }
        if (cacheable) {
            write(key, plan);
        }
        return plan;
    }

    static Plan parse(String raw, String question) {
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
            LinkedHashSet<String> queries = new LinkedHashSet<>();
            for (JsonNode item : node.path("queries")) {
                String q = item.asText("").replaceAll("\\s+", " ").trim();
                if (q.length() >= 4 && q.length() <= 120) {
                    queries.add(q);
                }
                if (queries.size() >= 3) {
                    break;
                }
            }
            if (queries.isEmpty()) {
                queries.add(question);
            }
            String hyde = node.path("hyde").asText("").replaceAll("[`\"'“”]", "").trim();
            if (hyde.length() < 10) {
                hyde = null;
            } else if (hyde.length() > HYDE_MAX) {
                hyde = hyde.substring(0, HYDE_MAX);
            }
            return new Plan(new ArrayList<>(queries), hyde);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean cacheable(String question) {
        return question.length() >= 10 && !ANAPHORA.matcher(question).find();
    }

    private Plan read(String key) {
        if (redis == null) {
            return null;
        }
        try {
            String value = redis.opsForValue().get(key);
            return value == null ? null : json.readValue(value, Plan.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void write(String key, Plan plan) {
        if (redis == null) {
            return;
        }
        try {
            redis.opsForValue().set(key, json.writeValueAsString(plan), 7, TimeUnit.DAYS);
        } catch (Exception ignored) {
        }
    }

    private static String cacheKey(String kbName, String question) {
        String raw = String.valueOf(kbName) + "|" + question;
        return CACHE_PREFIX + DigestUtils.md5DigestAsHex(raw.getBytes(StandardCharsets.UTF_8));
    }
}
