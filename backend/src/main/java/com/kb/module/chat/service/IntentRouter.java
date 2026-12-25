package com.kb.module.chat.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.module.admin.service.ModelConfigService;
import com.kb.module.rag.client.LlmClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Slf4j
@Component
public class IntentRouter {

    public record Verdict(String intent, String keyword, String source) {

        static Verdict doc(String keyword, String source) {
            return new Verdict("doc_search", keyword == null ? "" : keyword, source);
        }

        static Verdict rag(String source) {
            return new Verdict("rag_search", "", source);
        }

        public boolean docSearch() {
            return "doc_search".equals(intent);
        }
    }

    @FunctionalInterface
    public interface RouteModel {
        String complete(String system, String user, Duration timeout, int maxTokens);
    }

    private static final String CACHE_PREFIX = "kb:route:";
    private static final int MAX_TOKENS = 64;
    private static final int KEYWORD_MAX = 40;
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Pattern KEYWORD_NOISE = Pattern.compile("[《》「」『』\"'`<>|\\\\/:*?\\s]+");
    private static final Pattern PREDICATE = Pattern.compile(
            "(是多少|有多少|多少|怎么办|怎么样|怎么|为什么|为何|能否|可否|是否|必须|应当"
                    + "|什么条件|什么要求|什么区别|哪些|哪几|流程|步骤|条件|区别|作用|影响"
                    + "|规定|要求|多久|几层|几类|举例|例子)");
    private static final Pattern REFERENCE = Pattern.compile("^(那|有|还有|这个|那个)");
    private static final int SHAPE_MAX_LEN = 12;

    private static final String SYSTEM_PROMPT = """
            你是意图识别器。判断用户问题是在查找"文件名/文档"，还是询问文档内容。
            判定为 doc_search 的唯一条件：问句里明确出现"文档/文件/资料/目录/材料"这类词，
            并且想知道库里有没有、有哪些、在哪个文件里。
            其余情况一律 rag_search——包括"可以在宿舍养狗吗""我可以在学校开车吗"这类生活/制度内容提问。
            只输出一行 JSON，不要解释、不要代码块：
            {"intent":"doc_search","keyword":"检索词"}
            {"intent":"rag_search"}
            keyword 只填核心名词（文件名、技术名词、主题词），不要带"文档/文件/有没有"等词，
            绝不填完整问句或口语（反例："我可以在学习开车"）；无法提取时给空字符串。""";

    private final RouteModel model;
    private final StringRedisTemplate redis;
    private final ModelConfigService modelConfigService;

    @Value("${kb.rag.router-enabled:true}")
    private boolean enabled = true;

    @Value("${kb.rag.router-model:}")
    private String routerModel = "";

    @Value("${kb.rag.router-timeout-ms:1500}")
    private int timeoutMs = 1500;

    @Value("${kb.rag.router-always:false}")
    private boolean always = false;

    @Autowired
    public IntentRouter(LlmClient llmClient, StringRedisTemplate redis, ModelConfigService modelConfigService) {
        this.redis = redis;
        this.modelConfigService = modelConfigService;
        this.model = (system, user, timeout, maxTokens) -> llmClient.complete(
                resolveModel(), List.of(
                        Map.of("role", "system", "content", system),
                        Map.of("role", "user", "content", user)), timeout, maxTokens);
    }

    IntentRouter(RouteModel model, StringRedisTemplate redis, boolean alwaysRoute) {
        this.model = model;
        this.redis = redis;
        this.modelConfigService = null;
        this.always = alwaysRoute;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmup() {
        if (!enabled) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            long t = System.currentTimeMillis();
            String reply = model.complete(SYSTEM_PROMPT, "当前问题：测试", Duration.ofSeconds(8), MAX_TOKENS);
            log.info("intent router warmup: {}ms ok={}", System.currentTimeMillis() - t, reply != null);
        });
    }

    public Verdict route(String question, String historyHint) {
        return route(question, historyHint, null);
    }

    public Verdict route(String question, String historyHint, String previousRoute) {
        String q = normalize(question);
        if (q.isEmpty()) {
            return Verdict.rag("empty");
        }
        // 所有分支的产出都必须过同一道硬门禁：没有文档类名词 / 关键词是口语整句 → 一律 RAG
        return guard(routeInternal(q, historyHint, previousRoute), q);
    }

    private Verdict routeInternal(String q, String historyHint, String previousRoute) {
        if (!enabled) {
            return DocSearchRouter.isDocumentSearchIntent(q)
                    ? Verdict.doc(DocSearchRouter.extractKeyword(q), "regex")
                    : Verdict.rag("regex");
        }
        if (DocSearchRouter.isDocumentSearchIntent(q)) {
            return Verdict.doc(DocSearchRouter.extractKeyword(q), "regex");
        }
        if (inherit(q, previousRoute)) {
            return Verdict.doc(DocSearchRouter.extractKeyword(q), "inherit");
        }
        if (!always) {
            return Verdict.rag("shape");
        }
        Verdict cached = readCache(q);
        if (cached != null) {
            return cached;
        }
        Verdict fromModel = callModel(q, historyHint);
        if (fromModel == null) {
            log.warn("intent router fallback, question={}", clip(q, 40));
            return Verdict.rag("fallback");
        }
        writeCache(q, fromModel);
        return fromModel;
    }

    /**
     * 目录意图硬门禁。四条来源（正则 / 会话继承 / 模型 / Redis 缓存）全部在这里收口：
     * 1) 问句必须显式出现"文档/文件/资料/目录/材料"，否则只是内容提问；
     * 2) 检索词必须像文件名，抽出来是"我可以在学习开车"这种口语整句就整句抛回 RAG，
     *    绝不拿它去 like 标题（历史事故：秒回"没有标题包含『我可以在学习开车』的文档"）。
     */
    private Verdict guard(Verdict verdict, String question) {
        if (!verdict.docSearch()) {
            return verdict;
        }
        if (!DocSearchRouter.hasDocNoun(question)) {
            log.info("doc route rejected, no doc noun: {}", clip(question, 40));
            return Verdict.rag("guard");
        }
        if (!DocSearchRouter.isUsableKeyword(verdict.keyword())) {
            log.info("doc route rejected, spoken keyword=[{}]: {}", verdict.keyword(), clip(question, 40));
            return Verdict.rag("guard");
        }
        return verdict;
    }

    /**
     * 会话已处于目录模式时，只继承"仍然在说文档"的短句。
     * 必须同时带文档类名词，否则"可以在宿舍养狗吗"这类内容提问会被上一轮的目录状态带跑。
     */
    private static boolean inherit(String question, String previousRoute) {
        if (!"doc_search".equals(previousRoute) || question.length() > SHAPE_MAX_LEN) {
            return false;
        }
        if (!DocSearchRouter.hasDocNoun(question)) {
            return false;
        }
        if (!PREDICATE.matcher(question).find()) {
            return true;
        }
        return REFERENCE.matcher(question).find();
    }

    private Verdict callModel(String question, String historyHint) {
        try {
            String user = historyHint != null && !historyHint.isBlank()
                    ? "上一轮问题：" + clip(historyHint, 80) + "\n当前问题：" + question
                    : "当前问题：" + question;
            return parseVerdict(model.complete(SYSTEM_PROMPT, user, Duration.ofMillis(timeoutMs), MAX_TOKENS));
        } catch (Exception e) {
            log.warn("intent router error: {}", e.getMessage());
            return null;
        }
    }

    static Verdict parseVerdict(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(raw.substring(start, end + 1));
            String intent = node.path("intent").asText("").trim();
            if ("doc_search".equalsIgnoreCase(intent)) {
                return Verdict.doc(cleanKeyword(node.path("keyword").asText("")), "llm");
            }
            if ("rag_search".equalsIgnoreCase(intent)) {
                return Verdict.rag("llm");
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String cleanKeyword(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = KEYWORD_NOISE.matcher(raw).replaceAll("");
        return cleaned.length() > KEYWORD_MAX ? cleaned.substring(0, KEYWORD_MAX) : cleaned;
    }

    private Verdict readCache(String question) {
        if (redis == null) {
            return null;
        }
        try {
            String value = redis.opsForValue().get(cacheKey(question));
            if (value == null || value.isBlank()) {
                return null;
            }
            int split = value.indexOf('|');
            String intent = split < 0 ? value : value.substring(0, split);
            String keyword = split < 0 ? "" : value.substring(split + 1);
            return "doc_search".equals(intent) ? Verdict.doc(keyword, "cache") : Verdict.rag("cache");
        } catch (Exception e) {
            return null;
        }
    }

    private void writeCache(String question, Verdict verdict) {
        if (redis == null) {
            return;
        }
        try {
            String value = verdict.docSearch() ? "doc_search|" + verdict.keyword() : "rag_search|";
            redis.opsForValue().set(cacheKey(question), value, 7, TimeUnit.DAYS);
        } catch (Exception ignored) {
        }
    }

    private static String cacheKey(String question) {
        return CACHE_PREFIX + DigestUtils.md5DigestAsHex(question.getBytes(StandardCharsets.UTF_8));
    }

    private String resolveModel() {
        if (routerModel != null && !routerModel.isBlank()) {
            return routerModel;
        }
        if (modelConfigService != null) {
            return modelConfigService.current().getChatModel();
        }
        return null;
    }

    private static String normalize(String question) {
        if (question == null) {
            return "";
        }
        return question.replaceAll("[\\p{Cntrl}\\u200B-\\u200D\\uFEFF]", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String clip(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }
}
