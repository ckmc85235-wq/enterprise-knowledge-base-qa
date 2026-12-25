package com.kb.module.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.common.util.AnswerGuard;
import com.kb.common.util.CitationParser;
import com.kb.module.admin.entity.ModelConfig;
import com.kb.module.admin.service.AuditService;
import com.kb.module.admin.service.ModelConfigService;
import com.kb.module.chat.dto.ChatDtos;
import com.kb.module.chat.entity.ChatMessage;
import com.kb.module.chat.entity.ChatSession;
import com.kb.module.chat.mapper.ChatMessageMapper;
import com.kb.module.chat.mapper.ChatSessionMapper;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.kb.entity.KnowledgeBase;
import com.kb.module.kb.service.KbAccessService;
import com.kb.module.rag.client.EmbeddingClient;
import com.kb.module.rag.client.LlmClient;
import com.kb.module.rag.dto.SearchHit;
import com.kb.module.rag.service.HydeBuilder;
import com.kb.module.rag.service.NumericGuard;
import com.kb.module.rag.service.PromptBuilder;
import com.kb.module.rag.service.QueryGates;
import com.kb.module.rag.service.RelationGuard;
import com.kb.module.rag.service.ArticleIndex;
import com.kb.module.rag.service.ClaimGuard;
import com.kb.module.rag.service.ClaimVerifier;
import com.kb.module.rag.service.ContentTermGuard;
import com.kb.module.rag.service.CitationBinder;
import com.kb.module.rag.service.CitationVerifier;
import com.kb.module.rag.service.QuoteExtractor;
import com.kb.module.rag.service.QueryPlanner;
import com.kb.module.rag.service.QueryType;
import com.kb.module.rag.service.RetrievalService;
import com.kb.module.rag.service.SubjectFilter;
import com.kb.module.rag.service.SynonymBridge;
import com.kb.security.SecurityContext;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    // v2：清洗逻辑升级（重复句折叠/角标剔除）后，旧版本缓存条目不再命中，由 TTL 自然淘汰
    private static final String CACHE_KEY_PREFIX = "kb:cache:v3:";

    /** 测试/消融时置 false：既不读也不写答案缓存，避免"改完没效果"其实是回放旧答案 */
    @org.springframework.beans.factory.annotation.Value("${kb.rag.cache-enabled:true}")
    private boolean cacheEnabled = true;
    private static final double CACHE_SIM_THRESHOLD = 0.90;
    private static final int CACHE_MAX_ENTRIES = 10;
    private static final Duration CACHE_TTL = Duration.ofDays(7);

    /** 单用户同时进行的流式问答上限：限流按请求数计，挡不住同一用户开多条并发流占满线程池 */
    private static final int MAX_CONCURRENT_STREAMS = 2;
    private static final String STREAM_SLOT_PREFIX = "kb:stream:";
    private static final Duration STREAM_SLOT_TTL = Duration.ofMinutes(5);

    private static final RedisScript<Long> ACQUIRE_SLOT = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) "
                    + "if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                    + "if c > tonumber(ARGV[2]) then redis.call('DECR', KEYS[1]) return 0 end "
                    + "return 1", Long.class);

    private static final RedisScript<Long> RELEASE_SLOT = new DefaultRedisScript<>(
            "local c = redis.call('DECR', KEYS[1]) "
                    + "if c <= 0 then redis.call('DEL', KEYS[1]) end "
                    + "return c", Long.class);

    /** 目录检索答案里最多列出的文档数 */
    private static final int DOC_ROUTE_LIST_LIMIT = 10;
    /** 检索前处理总预算：路由 + 改写 + 检索，超时直接拿原问题去生成 */
    private static final long PREPARE_BUDGET_MS = 8000;

    @org.springframework.beans.factory.annotation.Value("${kb.rag.hyde-enabled:true}")
    private boolean hydeEnabled = true;

    @org.springframework.beans.factory.annotation.Value("${kb.rag.hyde-min-score:0.35}")
    private double hydeMinScore = 0.35;

    /** 可答性门禁总开关，仅用于消融实验：关闭后边界题/极性题会走正常生成 */
    @org.springframework.beans.factory.annotation.Value("${kb.rag.gates-enabled:true}")
    private boolean gatesEnabled = true;

    /** 引文抽取为空但检索分高于此值：判定为抽取器失手而非库里没有，退回前两块 + 保守生成 */
    private static final double QUOTE_EMPTY_CONSERVATIVE_SCORE = 0.8;

    /**
     * 引文抽取为空、检索分高于此值但低于保守阈值：库里同主题有料，直接给条款原文。
     *
     * <p>取 0.09 而不是 0.35：按重排分实测（2026-11-17，手册库 910 块，30 题标定）真无关问题
     * 0.000~0.051（食堂、校车、快递、天气），相关但库里没答案 0.139~0.886（带电脑进教室 0.139），
     * 直接命中 0.42~0.997。两组的间隙是 0.051~0.139，阈值取几何中点才两边都留够余量：
     * 原值 0.12 贴着相关侧边界（只差 15%），任一相关题抖到 0.10 就会被误拒。
     */
    private static final double TOPIC_ONLY_SCORE = 0.09;

    /**
     * 抽取式作答：把命中的条款原样列出来，不经过生成模型。
     *
     * <p>回答"我能提供什么"而不是"我没有"——用户问"软件工程学习路线"，
     * 库里没有"路线"但有 23 块知识点，直接把章节列出来比一句"未涵盖"有用得多。
     */
    private String topicOnlyAnswer(String question, List<SearchHit> hits) {
        StringBuilder sb = new StringBuilder("资料未直接规定该问题的答案，以下是与该主题相关的内容：\n");
        int count = 0;
        for (SearchHit hit : hits) {
            if (count >= 3 || hit.getIndex() == null) {
                break;
            }
            // 低分块只是词面上蹭到了关键词，展示出来只会让人怀疑结果质量
            if (hit.getScore() != null && hit.getScore() < TOPIC_MIN_SCORE) {
                continue;
            }
            String text = hit.getContent() == null || hit.getContent().isBlank()
                    ? hit.getContext() : hit.getContent();
            if (text == null || text.isBlank()) {
                continue;
            }
            String heading = hit.getHeading() == null ? "" : hit.getHeading().trim();
            // 入库时可能把页眉当成标题（如"作者博客：xxx BLOG"），这种 heading 不能出现在回答里
            if (heading.isBlank() || BOILERPLATE.matcher(heading).find()) {
                heading = "";
            } else {
                heading = heading + "：";
            }
            String body = stripBoilerplate(text);
            if (body.isBlank()) {
                continue;
            }
            // 分数只反映"主题接近"，不保证"问的对象真的在块里"：问"带电脑去教室"会命中
            // 一堆「违纪处分」块。要求问句用词在块中出现，否则这条对用户毫无用处。
            if (!sharesTerm(question, body) && !sharesTerm(question, heading)) {
                continue;
            }
            sb.append("- ").append(heading)
                    .append(PromptBuilder.clip(firstSentence(body), 60))
                    .append(" [").append(hit.getIndex()).append("]；\n");
            count++;
        }
        // 只有一块命中可能是词面蹭到（问校车给"车辆管理"），也可能是唯一正解
        // （问"一切权力属于谁"只有宪法第二条）。用问句用词在命中块里的覆盖率区分：
        // 覆盖率高说明问题确实落在这块内容上，一条也列；覆盖率 0（食堂、校车）仍要求两条。
        int need = keywordCoverage(question, hits) >= 0.15 ? 1 : 2;
        return count < need ? "根据当前知识库文档，未查阅到关于该情况的具体规定。" : sb.toString();
    }

    /** TOPIC 档只展示相关度达标的内容，低于此值宁可少给一条 */
    private static final double TOPIC_MIN_SCORE = 0.3;

    /** 疑问/功能词，参与"问句用词是否命中"判断没有意义 */
    private static final java.util.Set<String> STOP_GRAMS = java.util.Set.of(
            "可以", "什么", "怎么", "能不", "不能", "是否", "哪些", "多少", "有没", "没有",
            "的话", "知道", "请问", "一下", "这个", "那个", "我们", "你们", "需要", "应该",
            // 通用词：问什么都会出现，命中它不代表块与该问题相关
            "处分", "学校", "学生", "规定", "行为", "情况", "问题", "内容");

    /** 校园场景高频同义：问「违规」，手册写「违纪」，字面对不上但指同一类 */
    private static final java.util.Map<String, String> TOPIC_SYNONYM = java.util.Map.of(
            "违规", "违纪", "违反", "违纪", "校规", "违纪", "规章", "违纪");

    /** 问句与文本是否有 2 字以上的实际用词重合（忽略疑问词） */
    private static boolean sharesTerm(String question, String text) {
        if (question == null || text == null) {
            return false;
        }
        String q = question.replaceAll("[\\s\\p{Punct}\\u3000-\\u303F]", "");
        String t = text.replaceAll("[\\s\\u3000]+", "");
        int valid = 0;
        int hits = 0;
        for (int i = 0; i + 2 <= q.length(); i++) {
            String gram = q.substring(i, i + 2);
            if (STOP_GRAMS.contains(gram)) {
                continue;
            }
            valid++;
            String synonym = TOPIC_SYNONYM.get(gram);
            if (t.contains(gram) || (synonym != null && t.contains(synonym))) {
                hits++;
            }
        }
        return hits >= 1 && valid > 0;
    }

    /** 取第一句：抽取式输出要像"要点"，不该把整段原文铺开 */
    private static String firstSentence(String body) {
        int end = -1;
        for (char mark : new char[]{'。', '；', ';', '!', '?', '！', '？'}) {
            int at = body.indexOf(mark);
            if (at > 6 && (end < 0 || at < end)) {
                end = at;
            }
        }
        String out = end > 0 ? body.substring(0, end) : body;
        return out.replaceAll("\\s+", " ").trim();
    }

    /** 文档元信息（博客署名、链接、版权声明）不构成回答内容，抽取式输出前先剔除 */
    private static final Pattern BOILERPLATE = Pattern.compile(
            "作者博客|博客园|CSDN|本文链接|版权归|未经.*许可|https?://|www\\.|BLOG",
            Pattern.CASE_INSENSITIVE);

    /** Markdown 残留：标题符、分隔线、列表符、引用符、代码围栏、强调符。原文是网页/笔记时大量存在 */
    private static final Pattern MD_NOISE = Pattern.compile(
            "^(#{1,6}\\s*|~{2,}.*|`{2,}.*|[-*—=]{2,}\\s*|[-*>+]\\s+|\\|+\\s*)|\\*\\*|__|`{1,3}");

    private static String stripBoilerplate(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("[\\n。；;]")) {
            String trimmed = MD_NOISE.matcher(line.trim()).replaceAll("").trim();
            trimmed = trimmed.replaceAll("\\*\\*|__|`", "");
            if (trimmed.length() < 4 || BOILERPLATE.matcher(trimmed).find()) {
                continue;
            }
            sb.append(trimmed).append('。');
        }
        return sb.toString();
    }
    /** 从口语关键词里抽英文/数字词元，用于"说要学 C"这类整句搜不到时的二次兜底 */
    private static final Pattern DOC_ASCII_TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9+#._-]{0,20}");

    public boolean tryAcquireStreamSlot(Long userId) {
        if (userId == null) {
            return false;
        }
        try {
            Long ok = redisTemplate.execute(ACQUIRE_SLOT, List.of(STREAM_SLOT_PREFIX + userId),
                    String.valueOf(STREAM_SLOT_TTL.toMillis()), String.valueOf(MAX_CONCURRENT_STREAMS));
            return ok != null && ok == 1L;
        } catch (Exception e) {
            log.warn("acquire stream slot failed: {}", e.getMessage());
            return true;
        }
    }

    public void releaseStreamSlot(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            redisTemplate.execute(RELEASE_SLOT, List.of(STREAM_SLOT_PREFIX + userId));
        } catch (Exception e) {
            log.warn("release stream slot failed: {}", e.getMessage());
        }
    }

    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final KbAccessService kbAccessService;
    private final RetrievalService retrievalService;
    private final LlmClient llmClient;
    private final EmbeddingClient embeddingClient;
    private final ModelConfigService modelConfigService;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final com.kb.module.admin.service.AdminService adminService;
    private final StringRedisTemplate redisTemplate;
    private final com.kb.common.util.RateLimiter rateLimiter;
    private final com.kb.module.ingestion.mapper.KbChunkMapper chunkMapper;
    private final com.kb.module.kb.mapper.KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbDocumentMapper documentMapper;
    private final IntentRouter intentRouter;
    private final HydeBuilder hydeBuilder;
    private final QueryPlanner queryPlanner;
    private final ClaimVerifier claimVerifier;
    private final QuoteExtractor quoteExtractor;
    @Qualifier("retrievalExecutor")
    private final Executor retrievalExecutor;
    @Qualifier("llmExecutor")
    private final Executor llmExecutor;

    public void checkRateLimit(Long userId) {
        rateLimiter.check("chat", userId, 30, "提问过于频繁，请稍后再试");
    }

    /** 推荐问题：每次触发 LLM 生成，限 20 次/分钟*/
    public void checkSuggestRateLimit(Long userId) {
        rateLimiter.check("suggest", userId, 20, "推荐问题请求过于频繁，请稍后再试");
    }

    /** 检索：每次触发 embedding 调用，限 60 次/分钟 */
    public void checkRetrieveRateLimit(Long userId) {
        rateLimiter.check("retrieve", userId, 60, "检索请求过于频繁，请稍后再试");
    }

    public List<ChatDtos.SessionVO> sessions(Long kbId) {
        return sessions(kbId, null);
    }

    /** days>0 时仅返回最近 N 天的会话 */
    public List<ChatDtos.SessionVO> sessions(Long kbId, Integer days) {
        Long userId = requireUser();
        LambdaQueryWrapper<ChatSession> wrapper = new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getUserId, userId)
                .orderByDesc(ChatSession::getUpdateTime);
        if (kbId != null) {
            wrapper.eq(ChatSession::getKbId, kbId);
        }
        if (days != null && days > 0) {
            wrapper.ge(ChatSession::getUpdateTime, LocalDateTime.now().minusDays(days));
        }
        List<ChatSession> rows = sessionMapper.selectList(wrapper.last("LIMIT 50"));
        if (rows.isEmpty()) {
            return new ArrayList<>();
        }
        java.util.Set<Long> kbIds = new java.util.HashSet<>();
        for (ChatSession session : rows) {
            if (session.getKbId() != null) {
                kbIds.add(session.getKbId());
            }
        }
        Map<Long, String> kbNames = new HashMap<>();
        if (!kbIds.isEmpty()) {
            for (com.kb.module.kb.entity.KnowledgeBase kb : knowledgeBaseMapper.selectBatchIds(kbIds)) {
                kbNames.put(kb.getId(), kb.getName() == null ? "" : kb.getName());
            }
        }
        List<ChatDtos.SessionVO> list = new ArrayList<>();
        for (ChatSession session : rows) {
            list.add(toSessionVO(session, kbNames));
        }
        return list;
    }

    public ChatDtos.SessionVO createSession(ChatDtos.SessionCreate req) {
        Long userId = requireUser();
        kbAccessService.requireRead(req.getKbId());
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setKbId(req.getKbId());
        session.setTitle(req.getTitle() == null || req.getTitle().isBlank() ? "新对话" : req.getTitle().trim());
        session.setDeleted(0);
        sessionMapper.insert(session);
        return toSessionVO(session);
    }

    public void deleteSession(Long id) {
        ChatSession session = mustOwn(id);
        sessionMapper.deleteById(session.getId());
    }

    public List<ChatDtos.MessageVO> messages(Long sessionId) {
        mustOwn(sessionId);
        List<ChatMessage> rows = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getId));
        List<ChatDtos.MessageVO> list = new ArrayList<>();
        for (ChatMessage row : rows) {
            list.add(toMessageVO(row));
        }
        return list;
    }

    public void feedback(Long messageId, String feedback, String reason, String note) {
        rateLimiter.check("feedback", SecurityContext.getUserId(), 20, "操作过于频繁");
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null || !"ASSISTANT".equals(message.getRole())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "message not found");
        }
        mustOwn(message.getSessionId());
        boolean dislike = "DISLIKE".equalsIgnoreCase(feedback);
        if (!dislike && "LIKE".equals(message.getFeedback())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "您已经点过赞了");
        }
        String value = dislike ? "DISLIKE" : "LIKE";
        message.setFeedback(value);
        if (dislike) {
            // 仅点踩记录原因；reason 非法或缺失时留空，不阻断反馈本身
            message.setFeedbackReason(normalizeReason(reason));
            String trimmed = note == null ? null : note.trim();
            message.setFeedbackNote(trimmed == null || trimmed.isEmpty() ? null : trimmed);
        } else {
            // 改为点赞时清空旧理由，避免后台按原因聚合时统计到已撤销的踩
            message.setFeedbackReason(null);
            message.setFeedbackNote(null);
        }
        messageMapper.updateById(message);
        if ("LIKE".equalsIgnoreCase(feedback)) {
            // 点赞 = 用户认可。异步 AI 审核（忠实度/完整性），通过则自动沉淀该问答对进原知识库
            final Long mid = messageId;
            final Long sid = message.getSessionId();
            // SecurityContext 是 ThreadLocal，异步线程取不到，必须在此处先取出
            final Long uid = SecurityContext.getUserId();
            try {
                llmExecutor.execute(() -> autoReviewLikedAnswer(mid, sid, uid));
            } catch (java.util.concurrent.RejectedExecutionException ex) {
                // 池满时丢弃审核任务：点赞本身已记录，不因此让用户吃 500
                log.warn("like review rejected, executor saturated: {}", messageId);
            }
        }
        String detail = value;
        if (message.getFeedbackReason() != null) {
            detail += ":" + message.getFeedbackReason();
        }
        if (message.getFeedbackNote() != null) {
            detail += ":" + message.getFeedbackNote();
        }
        auditService.log("FEEDBACK", String.valueOf(messageId), detail);
    }

    /**
     * 点赞答案的 AI 审核 + 自动沉淀：
     * AI 依据参考片段评估忠实度与完整性 → PASS 自动写入原知识库（问答对固化），
     * 否则记入 LIKE_REVIEW_QUEUED 供后台人工甄别。
     */
    private void autoReviewLikedAnswer(Long messageId, Long sessionId, Long uploaderId) {
        try {
            ChatMessage answerMsg = messageMapper.selectById(messageId);
            ChatMessage question = messageMapper.selectOne(new LambdaQueryWrapper<ChatMessage>()
                    .eq(ChatMessage::getSessionId, sessionId)
                    .eq(ChatMessage::getRole, "USER")
                    .lt(ChatMessage::getId, messageId)
                    .orderByDesc(ChatMessage::getId)
                    .last("LIMIT 1"));
            ChatSession session = sessionMapper.selectById(sessionId);
            if (answerMsg == null || question == null || session == null || session.getKbId() == null) {
                return;
            }
            ModelConfig config = modelConfigService.current();
            if (!llmClient.available()) {
                auditService.log("LIKE_REVIEW_QUEUED", String.valueOf(messageId), "llm unavailable");
                return;
            }
            String prompt = "你是 RAG 问答质量审核员。根据【参考片段】评估【回答】是否忠实且完整，"
                    + "值得作为标准问答对沉淀进知识库。\n【问题】" + question.getContent()
                    + "\n【回答】" + com.kb.module.rag.service.PromptBuilder.clip(answerMsg.getContent(), 1200)
                    + "\n【参考片段】" + com.kb.module.rag.service.PromptBuilder.clip(
                            answerMsg.getRefs() == null ? "" : answerMsg.getRefs(), 1600)
                    + "\n只输出 PASS，或输出 REVIEW:原因（30 字内）。";
            String verdict = llmClient.complete(config.getChatModel(), List.of(Map.of("role", "user", "content", prompt)));
            boolean pass = verdict != null && verdict.trim().toUpperCase().startsWith("PASS");
            if (pass) {
                adminService.autoIngestLikedAnswer(messageId, session.getKbId(), uploaderId);
                auditService.log("LIKE_AUTO_INGEST", String.valueOf(messageId), "kb=" + session.getKbId());
            } else {
                auditService.log("LIKE_REVIEW_QUEUED", String.valueOf(messageId),
                        verdict == null ? "" : com.kb.module.rag.service.PromptBuilder.clip(verdict.trim(), 120));
            }
        } catch (Exception e) {
            log.warn("auto review liked answer failed: {}", e.getMessage());
            auditService.log("LIKE_REVIEW_QUEUED", String.valueOf(messageId), "error: " + e.getMessage());
        }
    }

    private static final String SUGGEST_CACHE_PREFIX = "kb:suggest:";
    private static final List<String> FALLBACK_SUGGESTIONS = List.of(
            "这个知识库主要包含哪些内容？",
            "帮我总结一下库里的核心规定",
            "有哪些常见的流程或手续需要了解？",
            "库里提到的关键时间节点有哪些？",
            "相关的责任和义务是如何规定的？",
            "可以给我一个概览吗？",
            "有哪些注意事项或限制条件？",
            "如何申请或办理相关事项？");

    /** 拒答时给"你可能是想问"：用原问题 + 命中的条款现场生成，失败才退回库级推荐 */
    private List<String> refusalSuggestions(String question, List<SearchHit> hits, Long kbId) {
        try {
            List<String> derived = deriveSuggestions(question, hits);
            if (derived.size() >= 2) {
                return derived.size() > 3 ? derived.subList(0, 3) : derived;
            }
        } catch (Exception e) {
            log.warn("derive suggestions failed: {}", e.getMessage());
        }
        // 衍生不出来说明问题与库内容无关，此时推库级话题只是噪音（问「食堂几点」给「高教法立法依据」）
        return List.of();
    }

    private List<String> deriveSuggestions(String question, List<SearchHit> hits) {
        if (!llmClient.available() || hits == null || hits.isEmpty()) {
            return List.of();
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (SearchHit hit : hits) {
            if (n++ >= 3) {
                break;
            }
            String text = hit.getContent() == null || hit.getContent().isBlank() ? hit.getContext() : hit.getContent();
            if (text != null && !text.isBlank()) {
                sb.append("- ").append(PromptBuilder.clip(text, 220)).append('\n');
            }
        }
        if (sb.length() == 0) {
            return List.of();
        }
        String prompt = "用户问：\"" + question + "\"。知识库里与它最接近的条款：\n" + sb
                + "\n给出 3 个用户可能真正想问、且上述条款能回答的问题，每个不超过 20 字，"
                + "只输出问题、每行一个、不要编号、不要解释，不要编造条款里没有的内容。";
        String raw = llmClient.complete(modelConfigService.current().getChatModel(),
                List.of(Map.of("role", "user", "content", prompt)),
                java.time.Duration.ofMillis(4000), 160, 0.0, 0.9);
        // 闸门：每条追问必须含有所给条款里的词。否则模型会把原问题换个说法交差
        // （问「食堂几点开门」回三个「食堂营业时间」，点了还是拒答）。
        String clauseText = sb.toString();
        List<String> out = new ArrayList<>();
        for (String line : raw.split("\n")) {
            String t = line.trim().replaceAll("^[0-9、.\\-\\s]+", "").replaceAll("[\"\\[\\]]", "").trim();
            if (t.length() < 4 || t.length() > 30 || out.contains(t)) {
                continue;
            }
            if (!sharesTerm(t, clauseText)) {
                log.info("derive suggestion rejected (no clause term): {}", t);
                continue;
            }
            out.add(t);
            if (out.size() >= 3) {
                break;
            }
        }
        return out;
    }

    /** 只要缓存里的推荐问题，不触发 LLM：拒答时用来给"换个问法"的具体选项 */
    public List<String> cachedSuggestions(Long kbId) {
        if (kbId == null) {
            return List.of();
        }
        try {
            String cached = redisTemplate.opsForValue().get(SUGGEST_CACHE_PREFIX + kbId);
            if (cached == null || cached.isBlank()) {
                return List.of();
            }
            List<String> list = objectMapper.readValue(cached,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            return list.size() > 3 ? list.subList(0, 3) : list;
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 知识库相关问题推荐：从该库真实分块采样，LLM 生成用户可能提问的问题（Redis 24h 缓存）。
     * 切库联动 + 前端定时轮换的数据源。
     */
    public List<String> suggestQuestions(Long kbId) {
        kbAccessService.requireRead(kbId);
        String key = SUGGEST_CACHE_PREFIX + kbId;
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                return objectMapper.readValue(cached, objectMapper.getTypeFactory().constructCollectionType(List.class, String.class));
            }
        } catch (Exception ignored) {
        }
        List<String> questions = FALLBACK_SUGGESTIONS;
        try {
            // ORDER BY RAND() 要在整个库的分块上排序，十万块之后每次切库都会卡一下。
            // 改成随机起点按主键顺序取 10 条（走主键索引，O(1) 定位）。
            List<com.kb.module.ingestion.entity.KbChunk> chunks = randomChunks(kbId, 10);
            if (!chunks.isEmpty()) {
                StringBuilder material = new StringBuilder();
                for (com.kb.module.ingestion.entity.KbChunk c : chunks) {
                    material.append("---\n").append(com.kb.module.rag.service.PromptBuilder.clip(c.getContent(), 400)).append('\n');
                }
                ModelConfig config = modelConfigService.current();
                if (llmClient.available()) {
                    String prompt = "以下是某个知识库的随机内容片段。请推断这个知识库的主题范围，"
                            + "并生成 8 个用户最可能向它提问的简短中文问题（每个不超过 20 字，只输出问题、每行一个、不要编号、不要解释）：\n"
                            + material;
                    String raw = llmClient.complete(config.getChatModel(), List.of(Map.of("role", "user", "content", prompt)));
                    List<String> parsed = new ArrayList<>();
                    for (String line : raw.split("\n")) {
                        String t = line.trim().replaceAll("^[0-9\u3001.\\-\\s]+", "").trim();
                        if (t.length() >= 4 && t.length() <= 40 && t.contains("？")) {
                            parsed.add(t);
                        }
                        if (parsed.size() >= 8) break;
                    }
                    if (parsed.size() >= 4) {
                        questions = parsed;
                    }
                }
            }
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(questions), java.time.Duration.ofHours(24));
        } catch (Exception e) {
            log.warn("suggest questions failed for kb {}: {}", kbId, e.getMessage());
        }
        return questions;
    }

    /** 随机起点按主键顺序取若干块：避免 ORDER BY RAND() 在大库上全量排序 */
    private List<com.kb.module.ingestion.entity.KbChunk> randomChunks(Long kbId, int limit) {
        com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.kb.module.ingestion.entity.KbChunk> bounds =
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<>();
        bounds.select("MIN(id) AS minId", "MAX(id) AS maxId").eq("kb_id", kbId);
        List<Map<String, Object>> rows = chunkMapper.selectMaps(bounds);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Object> values = new ArrayList<>(rows.get(0).values());
        if (values.size() < 2 || !(values.get(0) instanceof Number) || !(values.get(1) instanceof Number)) {
            return List.of();
        }
        long min = ((Number) values.get(0)).longValue();
        long max = ((Number) values.get(1)).longValue();
        long start = min + (long) (Math.random() * (max - min + 1));
        List<com.kb.module.ingestion.entity.KbChunk> out = new ArrayList<>(chunkMapper.selectList(
                new LambdaQueryWrapper<com.kb.module.ingestion.entity.KbChunk>()
                        .eq(com.kb.module.ingestion.entity.KbChunk::getKbId, kbId)
                        .ge(com.kb.module.ingestion.entity.KbChunk::getId, start)
                        .orderByAsc(com.kb.module.ingestion.entity.KbChunk::getId)
                        .last("LIMIT " + limit)));
        if (out.size() < limit) {
            out.addAll(chunkMapper.selectList(new LambdaQueryWrapper<com.kb.module.ingestion.entity.KbChunk>()
                    .eq(com.kb.module.ingestion.entity.KbChunk::getKbId, kbId)
                    .lt(com.kb.module.ingestion.entity.KbChunk::getId, start)
                    .orderByAsc(com.kb.module.ingestion.entity.KbChunk::getId)
                    .last("LIMIT " + (limit - out.size()))));
        }
        return out;
    }

    private boolean isRefusal(String answer) {
        return com.kb.common.util.AnswerGuard.isNoAnswer(answer);
    }

    private static final Set<String> FEEDBACK_REASONS = Set.of(
            "WRONG_ANSWER", "WRONG_CONTENT", "OUTDATED", "BAD_CITATION", "NOT_FOUND", "OTHER");

    private String normalizeReason(String reason) {
        if (reason == null) {
            return null;
        }
        String upper = reason.trim().toUpperCase();
        return FEEDBACK_REASONS.contains(upper) ? upper : null;
    }

    public void stream(Long userId, String username, String role, ChatDtos.StreamRequest req, SseEmitter emitter, AtomicBoolean cancelled) {
        SecurityContext.set(new SecurityContext.LoginUser(userId, username, role));
        try {
            long t0 = System.currentTimeMillis();
            KnowledgeBase kb = kbAccessService.requireRead(req.getKbId());
            ChatSession session = resolveSession(userId, req, kb);
            List<ChatMessage> history = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                    .eq(ChatMessage::getSessionId, session.getId())
                    .orderByAsc(ChatMessage::getId));
            String question = req.getQuestion().replaceAll("[\\p{Cntrl}\\u200B-\\u200D\\uFEFF]", "").trim();
            if (question.isEmpty()) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "提问内容为空");
            }
            ChatMessage userMessage = new ChatMessage();
            userMessage.setSessionId(session.getId());
            userMessage.setRole("USER");
            userMessage.setContent(question);
            userMessage.setCreateTime(LocalDateTime.now());
            messageMapper.insert(userMessage);
            auditRepeatAsk(session, question, userMessage.getId());

            long tRoute = System.currentTimeMillis();
            IntentRouter.Verdict verdict = intentRouter.route(question, lastUserQuestion(history), lastRoute(history));
            long routerMs = System.currentTimeMillis() - tRoute;
            if (verdict.docSearch()
                    && answerDocSearch(session, kb, question, verdict, emitter, cancelled, t0, routerMs)) {
                emitter.complete();
                return;
            }

            // ---- 2. 语义缓存：命中直接回放并结束本轮 ----
            float[] qv = null;
            try {
                qv = embeddingClient.embedQuery(question);
            } catch (Exception e) {
                log.warn("query embed failed: {}", e.getMessage());
            }
            double cacheTopSim = -1;
            boolean degraded = qv == null;
            CacheReplay replay = replayCachedAnswer(session, kb, question, qv, emitter, cancelled, t0, verdict, routerMs);
            cacheTopSim = replay.topSim();
            if (replay.hit()) {
                return;
            }
            ModelConfig config = modelConfigService.current();
            boolean summary = QueryType.isSummary(question);
            // ---- 3. 查询规划（改写 + 假设条文）与混合检索 ----
            long tRewrite = System.currentTimeMillis();
            final String rawQuestion = question;
            CompletableFuture<QueryPlanner.Plan> planFuture = Boolean.TRUE.equals(req.getDirectDocAsk()) || summary
                    ? CompletableFuture.completedFuture(new QueryPlanner.Plan(List.of(question), null))
                    : CompletableFuture.supplyAsync(() -> queryPlanner.plan(kb.getName(), rawQuestion,
                            recentHistory(history),
                            config.getEnableRewrite() != null && config.getEnableRewrite() == 1,
                            1500), llmExecutor);
            QueryPlanner.Plan plan = awaitPlan(planFuture, plannerTimeout(question), question);
            List<String> queries = plan.queries();
            String retrievalQuery = queries.get(0);
            // 同义词桥接：零延迟的字符串替换，额外开一路召回；同时把上位词拼进重排查询
            // 先看改写后的主查询，改写把具体词抹掉了就回退到用户原话
            SynonymBridge.Plan bridge = SynonymBridge.plan(queries, question);
            SynonymBridge.Expansion synonym = bridge.expansion();
            queries = bridge.queries();
            if (question.length() >= 8 && !queries.contains(question)) {
                List<String> withRaw = new ArrayList<>(queries);
                withRaw.add(0, question);
                queries = withRaw;
            }
            String rerankQuery = bridge.rerankQuery();
            if (synonym != null) {
                log.info("synonym bridge: [{}] -> [{}] terms={}", retrievalQuery, synonym.query(), synonym.terms());
            }
            long rewriteMs = System.currentTimeMillis() - tRewrite;
            com.kb.common.util.Metrics.plan(rewriteMs);
            long tRetrieval = System.currentTimeMillis();
            long budget = PREPARE_BUDGET_MS - (tRetrieval - t0);
            float[] queryVector = retrievalVector(qv, retrievalQuery, question);
            long tVec = System.currentTimeMillis();
            final List<String> retrievalQueries = queries;
            RetrievalService.RetrievalResult retrieval = retrieveWithin(budget, () -> retrievalQueries.size() > 1
                    ? retrievalService.multiQueryRetrieve(kb.getId(), rerankQuery, retrievalQueries)
                    : retrievalService.retrieveWithFlags(kb.getId(), retrievalQuery, queryVector));
            long tRet = System.currentTimeMillis();
            long quoteLatency = 0;
            com.kb.common.util.Metrics.retrieval(tRet - tRetrieval);
            log.info("retrieval stage: vector={}ms retrieve={}ms q={}", tVec - tRetrieval, tRet - tVec, question);
            List<SearchHit> hits = retrieval.hits();
            boolean rerankDegraded = retrieval.rerankDegraded();
            // CRAG 兜底：精排正常但最高分仍低于阈值，说明库里确实没有，直接拒绝而不是让模型硬编
            double bestScore = hits.isEmpty() || hits.get(0).getScore() == null ? 0 : hits.get(0).getScore();

            // HyDE：规划阶段已生成假设条文，这里只按需合并；未生成或失败才回退现场生成
            long tHyde = System.currentTimeMillis();
            boolean hydeUsed = false;
            if (!summary && HydeBuilder.shouldUse(hydeEnabled, degraded, retrieval.rerankApplied(), bestScore, hydeMinScore)) {
                String planned = plan.hyde();
                if (planned == null) {
                    planned = awaitPlan(planFuture, 600, question).hyde();
                }
                if (planned == null) {
                    planned = hydeBuilder.build(kb.getName(), retrievalQuery);
                }
                final String hydeText = planned;
                if (hydeText != null) {
                    List<SearchHit> baseHits = hits;
                    long hydeBudget = PREPARE_BUDGET_MS - (System.currentTimeMillis() - t0);
                    retrieval = retrieveWithin(hydeBudget, () -> retrievalService.extendWithQuery(
                            kb.getId(), rerankQuery, hydeText, baseHits));
                    hits = retrieval.hits();
                    rerankDegraded = retrieval.rerankDegraded();
                    double before = bestScore;
                    bestScore = hits.isEmpty() || hits.get(0).getScore() == null ? 0 : hits.get(0).getScore();
                    hydeUsed = true;
                    log.info("hyde used: score {} -> {}, text={}", String.format("%.3f", before),
                            String.format("%.3f", bestScore), PromptBuilder.clip(hydeText, 60));
                }
            }
            long hydeMs = System.currentTimeMillis() - tHyde;
            com.kb.common.util.Metrics.hyde(hydeMs);
            if (summary) {
                hits = summaryHits(kb, question, hits);
            } else {
                hits = SubjectFilter.filter(question, hits);
                hits = ContentTermGuard.filter(question, hits);
                // 过滤可能把最高分块剔掉，沿用过滤前的分数会让下面三档分流失准
                bestScore = hits.isEmpty() || hits.get(0).getScore() == null ? 0 : hits.get(0).getScore();
            }
            int hitIndex = 1;
            for (SearchHit hit : hits) {
                hit.setIndex(hitIndex++);
            }
            // ---- 4. 可答性门禁：边界 / 极性 ----
            QueryGates.Hit gate = gatesEnabled ? QueryGates.check(question, hits) : null;
            String gateAnswer = gate == null ? null : gate.answer();
            String gateKind = gate == null ? null : gate.kind();
            // 五种拒答来源输出同一句话，日志里分不出来；显式记录本次走的是哪条路
            String answerPath = gate == null ? "llm" : "gate:" + gateKind;
            // ---- 5. 引文抽取（Quote-First）：只把逐字引文喂给模型 ----
            List<SearchHit> promptHits = hits;
            // 引文抽取失败时是否走保守生成（禁止补全资料未写明的数值/条件）
            boolean conservative = false;
            // 模型实际看到的逐字引文：index -> 引文原文。引用回填以它为首选锚点，
            // 因为后续 mergeHits/Self-RAG 可能改写 hits，而引文与模型输出必然高度重合。
            Map<Integer, String> evidence = Map.of();
            if (!summary && gateAnswer == null && quoteExtractor.enabled()) {
                long tQuote = System.currentTimeMillis();
                List<QuoteExtractor.Quote> quotes = quoteExtractor.extract(question, hits);
                long quoteMs = System.currentTimeMillis() - tQuote;
                com.kb.common.util.Metrics.quote(quoteMs);
                quoteLatency = quoteMs;
                if (quoteMs > 800) {
                    log.info("quote slow {}ms q={}", quoteMs, question);
                }
                if (quotes != null && quotes.isEmpty()) {
                    // 抽取为空不等于库里没有：实测「可以在学校养猫吗」检索分 0.973、原文排第 2，
                    // 抽取器仍返回空。分数高说明检索确信有料，此时只给最相关的两块并开保守模式，
                    // 既保住召回，又不让模型在整块原文上自由发挥。
                    if (bestScore >= QUOTE_EMPTY_CONSERVATIVE_SCORE) {
                        promptHits = hits.subList(0, Math.min(2, hits.size()));
                        conservative = true;
                        answerPath = "llm:conservative";
                        log.info("quote extraction empty but retrieval confident({}), conservative mode with top-{}",
                                bestScore, promptHits.size());
                    } else if (bestScore >= TOPIC_ONLY_SCORE) {
                        // 库里确实有同主题内容，只是没有一句在回答这个问题。
                        // 与其说"未涵盖"，不如把检索到的条款原样交给用户——抽取式输出，零编造。
                        gateAnswer = topicOnlyAnswer(question, hits);
                        gateKind = "topic";
                        answerPath = "topic";
                        log.info("quote extraction empty, topic-only answer (bestScore={}) q={}", bestScore, question);
                    } else {
                        log.info("quote extraction empty, refusal (bestScore={}) q={}", bestScore, question);
                        gateAnswer = "根据当前知识库文档，未查阅到关于该情况的具体规定。";
                        gateKind = "quote";
                        answerPath = "quoteEmpty";
                    }
                } else if (quotes != null) {
                    promptHits = quoteHits(hits, quotes);
                    Map<Integer, String> quoted = new LinkedHashMap<>();
                    for (QuoteExtractor.Quote quote : quotes) {
                        quoted.put(quote.chunk(), quote.text());
                    }
                    evidence = quoted;
                }
            }
            boolean outOfScope = !summary && gateAnswer == null && retrieval.rerankApplied() && bestScore < 0.1;
            // 观测用：0.05~0.1 这个带里既有"相关但没答案"也有"完全无关"，单靠分数分不开。
            // 先记下问句实词在命中块里的覆盖率，攒样本再决定是否用它替代分数判定。
            log.info("scope signal: bestScore={} cover={} q={}", bestScore, keywordCoverage(question, hits), question);
            // 模型看到的是合并前的编号（PromptBuilder 用 hit.getIndex() 标【片段n】）。
            // mergeHits 会就地把同一批对象的 index 重排成 1..cap，所以必须先把"编号 → 块"记下来，
            // 否则模型写 [8]、引用卡只剩 [1][2]，两边序号对不上。
            Map<Integer, Long> shownIndex = new LinkedHashMap<>();
            Map<Long, SearchHit> shownByChunk = new LinkedHashMap<>();
            for (SearchHit hit : hits) {
                if (hit.getIndex() != null && hit.getChunkId() != null) {
                    shownIndex.put(hit.getIndex(), hit.getChunkId());
                    shownByChunk.put(hit.getChunkId(), hit);
                }
            }

            long tSelfRag0 = System.currentTimeMillis();
            long selfRagMs = 0;
            if (!summary && gateAnswer == null && selfRagEnabled && !outOfScope && !rerankDegraded && llmClient.available()) {
                if (!sufficient(question, hits, config)) {
                    String followup = followupQuery(question, hits, config);
                    if (followup != null && !followup.isBlank()) {
                        float[] followVector = retrievalVector(qv, followup, question);
                        List<SearchHit> extra = retrieveWithin(PREPARE_BUDGET_MS - (System.currentTimeMillis() - t0),
                                () -> retrievalService.retrieveWithFlags(kb.getId(), followup, followVector)).hits();
                        if (!extra.isEmpty()) {
                            hits = mergeHits(hits, extra, config.getPromptTopN() == null ? 5 : config.getPromptTopN());
                            bestScore = hits.isEmpty() || hits.get(0).getScore() == null ? 0 : hits.get(0).getScore();
                            outOfScope = retrieval.rerankApplied() && bestScore < 0.1;
                        }
                    }
                    if (outOfScope) {
                        log.info("self-rag: still out of scope after one retry");
                    }
                }
            }

            // 拒答前先查一次文档目录：命中的话给文档清单，而不是一句"未涵盖"
            String catalogHint = null;
            if (gateAnswer == null && outOfScope) {
                catalogHint = catalogAnswer(kb.getId(), question);
                if (catalogHint != null) {
                    outOfScope = false;
                    hits = List.of();
                }
            }

            selfRagMs = System.currentTimeMillis() - tSelfRag0;
            retrieval.timings().selfRagMs = selfRagMs;
            retrieval.timings().quoteMs = quoteLatency;
            long retrievalMs = (tRet - tRetrieval) + selfRagMs;
            log.info("retrieval breakdown: first={}ms selfRag={}ms total={}ms q={}", tRet - tRetrieval, selfRagMs, retrievalMs, question);
            // 按模型看到的编号还原引用卡：编号 → 块，保证 [n] 与卡片序号一一对应
            List<SearchHit> citationHits = new ArrayList<>();
            for (Map.Entry<Integer, Long> entry : shownIndex.entrySet()) {
                SearchHit hit = shownByChunk.get(entry.getValue());
                if (hit == null) {
                    continue;
                }
                hit.setIndex(entry.getKey());
                citationHits.add(hit);
            }
            if (citationHits.isEmpty()) {
                citationHits = hits;
            }
            List<ChatDtos.Citation> citations = toCitations(citationHits, evidence);

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("sessionId", session.getId());
            meta.put("retrievalQuery", retrievalQuery);
            meta.put("expandedQueries", queries.size() > 1 ? queries : List.of());
            if (synonym != null) {
                meta.put("synonym", synonym.query());
            }
            if (hydeUsed) {
                meta.put("hyde", true);
            }
            meta.put("kbName", kb.getName() == null ? "" : kb.getName());
            meta.put("cached", false);
            if (gateAnswer != null) {
                meta.put("gate", gateKind);
            }
            if (promptHits != hits) {
                meta.put("grounded", true);
            }
            if (summary) {
                meta.put("summary", true);
            }
            send(emitter, "meta", meta);
            // citations 不在生成前下发：那时还不知道会不会拒答，提前发送会让拒答也带上引用卡。
            // 统一在答案定稿后按 found(used) 下发一次。

            StringBuilder answer = new StringBuilder();
            long firstTokenMs = 0;
            long generateMs = 0;
            boolean llmUsed = false;
            log.info("answer path {} q={}", answerPath, question);
            com.kb.common.util.Metrics.answer(gateAnswer != null && AnswerGuard.isRefusalOnly(gateAnswer) || outOfScope);
            if (gateAnswer != null) {
                streamLocal(gateAnswer, answer, emitter, cancelled, 40, 6L);
            } else if (catalogHint != null) {
                streamLocal(catalogHint, answer, emitter, cancelled, 40, 6L);
            } else if (outOfScope) {
                answerPath = "outOfScope";
                streamLocal(com.kb.common.util.AnswerGuard.NO_ANSWER, answer, emitter, cancelled);
            } else if (!llmClient.available()) {
                streamLocal(localAnswer(hits), answer, emitter, cancelled);
            } else {
                llmUsed = true;
                List<Map<String, String>> messages = buildMessages(config, history, question, promptHits, summary,
                        conservative, question.length() <= 12);
                long tLlm = System.currentTimeMillis();
                AtomicLong firstToken = new AtomicLong(0);
                llmClient.stream(config.getChatModel(), messages, delta -> {
                    if (cancelled.get()) {
                        return;
                    }
                    firstToken.compareAndSet(0, System.currentTimeMillis() - tLlm);
                    answer.append(delta);
                    send(emitter, "delta", Map.of("text", delta));
                }, cancelled::get, question.length() <= 12 ? 400 : 900);
                // 用户感知首字：从请求开始算，不是从模型开始输出算
                firstTokenMs = firstToken.get() + (tLlm - t0);
                com.kb.common.util.Metrics.firstToken(firstTokenMs);
                generateMs = System.currentTimeMillis() - tLlm;
            }

            if (cancelled.get()) {
                // 用户点了"停止生成"：已生成的内容必须留在历史里，不能因为他主动中断就整段丢弃
                String partial = answer.toString().stripTrailing();
                log.warn("客户端已断开，保存已生成内容 length={}", partial.length());
                if (!partial.isBlank()) {
                    char last = partial.charAt(partial.length() - 1);
                    if ("。！？!?；;.…".indexOf(last) < 0) {
                        partial = partial + "。";
                    }
                    try {
                        String partialTimings = objectMapper.writeValueAsString(Map.of(
                                "interrupted", true,
                                "totalMs", System.currentTimeMillis() - t0));
                        persistAssistant(session, partial, citedOnly(partial, citations), partialTimings);
                        finishSession(session, question);
                    } catch (Exception e) {
                        log.warn("persist interrupted answer failed: {}", e.getMessage());
                    }
                }
                return;
            }

            // 检索无相关内容时的本地兜底：空输出/拒答一律收敛为标准话术，杜绝沉默与含糊搪塞
            String streamedText = answer.toString();
            // gate/topic 的文本是本服务自己构造的（"资料未直接规定…+相关条款"），
            // 短且不带角标时会被 isNoAnswer 判成拒答话术整段替换，导致同类问题一次答一次拒。
            boolean selfComposed = gateAnswer != null || catalogHint != null;
            String standardized = selfComposed ? streamedText : com.kb.common.util.AnswerGuard.standardize(streamedText);
            // 模型自己说"未查阅到"时 standardize 不会替换，此前被当成正常答案，
            // 结果 top1 兜底给拒答挂了一张引用卡。拒答必须识别为拒答。
            boolean refusal = AnswerGuard.isRefusalOnly(standardized);
            // 「资料未规定处分与入党的关系。」这类短句是有效的否定结论，整段换成通用拒答会丢信息。
            // 仍按拒答处理（不挂引用卡），但保留原话。
            boolean negativeFinding = refusal && !selfComposed
                    && java.util.regex.Pattern.compile("^(?:资料|原文|手册|规定|现行|本)[^。]{0,30}(?:未|没有|无)[^。]{0,10}(?:规定|明确|提及|说明|载明)[^。]{0,20}。?$")
                    .matcher(standardized.trim()).matches();
            if (refusal && !negativeFinding) {
                answer.setLength(0);
                // 模型自己写的拒答句里常残留 [1]，拒答不该带任何角标
                answer.append(standardized.replaceAll("\\s*\\[\\d+]", ""));
            }
            // ---- 6. 后置校验与引用收口 ----
            String streamed = answer.toString();
            // 模型常把"参考资料"写成 [35(一)]/[第三十五条]/[条一、二]，先把它们统一成片段序号 [n]。
            // 只允许挂本次真正会下发的引用序号，否则挂了也会被 filterCited 当无效角标删掉。
            java.util.Set<Integer> allowedIndexes = new java.util.HashSet<>();
            for (ChatDtos.Citation citation : citations) {
                if (citation.getIndex() != null) {
                    allowedIndexes.add(citation.getIndex());
                }
            }
            String bound = gateAnswer != null ? streamed
                    : CitationBinder.bind(streamed, citationHits, evidence, allowedIndexes);
            // 关系断言校验：资料里两个对象各自出现、但没有一句话把它们连起来时，删掉模型自己建立的因果
            if (gateAnswer == null) {
                bound = RelationGuard.filter(bound, hits);
            }
            if (!bound.equals(streamed)) {
                log.info("citation bind applied: {} -> {} chars, allowed={}", streamed.length(), bound.length(), allowedIndexes);
            }
            String citedText = gateAnswer != null ? bound : CitationVerifier.verify(bound, hits);
            // 引文抽取成功只说明"喂给模型什么"，不是"跳过校验"的理由。
            // 此前 grounded 一起短路 ClaimGuard 与 ClaimVerifier，等于召回越好、防线越松。
            String guarded = gateAnswer != null || summary ? citedText : ClaimGuard.filter(citedText, hits);
            boolean refusalAnswer = AnswerGuard.isRefusalOnly(citedText);
            String verified = gateAnswer != null || summary || refusalAnswer
                    ? citedText : claimVerifier.verify(guarded, hits, question);
            if (gateAnswer == null && !summary) {
                verified = NumericGuard.check(verified, hits);
            }
            String reason = "dedupe";
            if (!verified.equals(guarded)) {
                reason = "claim";
            } else if (!guarded.equals(citedText) || !citedText.equals(bound) || !bound.equals(streamed)) {
                reason = "citation";
            }
            CitedResult cited = filterCited(verified, citations);
            // 内部术语兜底：prompt 已禁止提【资料】/片段，模型偶尔仍会漏出来（实测“【资料】仅说明……”）
            String citedAnswer = scrubInternal(cited.answer());
            if (citedAnswer == null || citedAnswer.isBlank()) {
                // 后置校验把句子全删光了（手机被没收这类问句，判官逐句判 not_mentioned），
                // 不能给前端一个空白气泡：退回标准拒答，并且不挂引用卡。
                log.info("answer dropped to empty after verification, fallback to refusal");
                citedAnswer = "本知识库中未涵盖该问题的具体内容，请尝试换个问法。";
                cited = new CitedResult(citedAnswer, List.of(), cited.hallucinated(), 0);
                outOfScope = true;
            } else {
                cited = new CitedResult(citedAnswer, cited.used(), cited.hallucinated(), cited.weak());
            }
            // 唯一出口：后置校验可能把正文换成了拒答话术（ClaimVerifier 删空时），
            // 而 refusal 是生成后就算好的，此刻不会跟着变。这里重算一次，保证
            // 「拒答 ⇒ 没有引用卡」这条不变量不依赖各环节的执行顺序。
            boolean finalRefusal = refusal || AnswerGuard.isRefusalOnly(cited.answer())
                    || AnswerGuard.isNoAnswer(cited.answer());
            if (finalRefusal && !cited.used().isEmpty()) {
                log.info("finalize: answer is refusal but {} citation(s) attached, dropping", cited.used().size());
                cited = new CitedResult(cited.answer().replaceAll("\\s*\\[\\d+]", ""), List.of(),
                        cited.hallucinated(), cited.weak());
            }
            // 兜底：给出的是实质答案、却没有任何可识别角标（模型换了标记格式、或被后续清洗删掉），
            // 就挂检索最高分那一块。宁可给一张可能不够精确的卡，也不要"有答案、零来源"。
            // 兜底只在"答案确实来自该块"时挂：实测 33% 的回答走兜底，挂的是检索第一名，
            // 与答案往往毫无关系，这是"引用卡对不上"的直接来源
            boolean topHonest = !citations.isEmpty()
                    && CitationBinder.overlapWith(cited.answer(), citations.get(0).getContent()) >= 8;
            if (cited.used().isEmpty() && !finalRefusal && !summary && !citations.isEmpty()
                    && citations.get(0).getIndex() != null && !cited.answer().isBlank() && topHonest) {
                String topped = cited.answer().stripTrailing() + " [" + citations.get(0).getIndex() + "]";
                CitedResult retried = filterCited(topped, citations);
                if (!retried.used().isEmpty()) {
                    log.info("citation fallback to top1 [{}]", citations.get(0).getIndex());
                    cited = retried;
                    reason = "citation";
                }
            }
            markPrimaryArticles(cited.answer(), cited.used());
            if (!cited.answer().contentEquals(streamed)) {
                // 流式期间用户已看到原始文本，清洗后有变化（幻觉角标剔除/重复句折叠）则下发修正版本
                answer.setLength(0);
                answer.append(cited.answer());
                send(emitter, "fix", Map.of(
                        "text", cited.answer(), "fixed", cited.hallucinated(), "reason", reason));
            } else if (refusal) {
                // 拒答兜底替换了正文（模型常把拒答话说两遍），但上面分支不会触发，
                // 必须单独下发修正，否则用户看到的仍是流式期间重复的原始拒答文本
                send(emitter, "fix", Map.of("text", cited.answer(), "fixed", 0, "reason", "refusal"));
            }
            List<ChatDtos.Citation> used = finalRefusal || outOfScope ? List.of()
                    : fillQuotesFromAnswer(cited.used(), cited.answer());
            // 用"真正被引用"的集合覆盖此前下发的全量检索结果，避免无关片段出现在引用卡
            send(emitter, "citation", used);
            String timingsJson = null;
            try {
                timingsJson = objectMapper.writeValueAsString(Map.of(
                        "rewriteMs", rewriteMs, "retrievalMs", retrievalMs,
                        "embedMs", retrieval.timings().embedMs, "bm25Ms", retrieval.timings().bm25Ms,
                        "knnMs", retrieval.timings().knnMs, "rerankMs", retrieval.timings().rerankMs,
                        "firstTokenMs", firstTokenMs, "generateMs", generateMs,
                        "totalMs", System.currentTimeMillis() - t0));
            } catch (Exception ignored) {
            }
            ChatMessage assistant = persistAssistant(session, cited.answer(), used, timingsJson);
            finishSession(session, question);
            sendDone(emitter, assistant.getId(), session.getId(), false, cacheTopSim, cited.hallucinated(), degraded, finalRefusal || outOfScope, rerankDegraded,
                    retrieval.timings(), rewriteMs, routerMs, verdict.source(), hydeMs, retrievalMs, firstTokenMs, generateMs, System.currentTimeMillis() - t0,
                    finalRefusal || outOfScope ? refusalSuggestions(question, hits, kb.getId()) : List.of());
            if (llmUsed && qv != null && !cancelled.get() && answer.length() > 0 && !finalRefusal && !isRefusal(answer.toString())) {
                if (cacheEnabled) {
                    writeCache(kb.getId(), question, qv, used, cited.answer());
                }
            }
            emitter.complete();
        } catch (Exception e) {
            if (isClientDisconnect(e)) {
                log.warn("客户端已断开，取消本次问答落库（连接重置触发）");
                return;
            }
            if (e instanceof BusinessException) {
                log.warn("chat stream failed: {}", e.getMessage());
                try {
                    send(emitter, "error", Map.of("message", e.getMessage() == null ? "对话失败" : e.getMessage()));
                    emitter.complete();
                } catch (Exception ignored) {
                    emitter.completeWithError(e);
                }
                return;
            }
            // 任何未预期的底层异常（DNS 解析失败、连接超时、上游 5xx 等）都不把原文透给前端
            log.error("chat stream failed", e);
            try {
                send(emitter, "error", Map.of("message", "AI 服务繁忙，请稍后重试"));
                emitter.complete();
            } catch (Exception ignored) {
                emitter.completeWithError(e);
            }
        } finally {
            SecurityContext.clear();
            releaseStreamSlot(userId);
        }
    }

    /** 会话模式：最近 6 条回答里出现过目录检索，就认为会话仍处于"看文档"状态 */
    /**
     * 重复提问的隐性信号，两级判定：
     * ① 同会话逐字重复 = REPEAT_ASK（确定）；
     * ② 逐字未命中时，与最近 3 条 USER 消息做字符级相似度比对（Jaccard/LCS ≥ 0.6）= REPEAT_ASK_LIKELY。
     */
    private void auditRepeatAsk(ChatSession session, String question, Long messageId) {
        Long priorSame = messageMapper.selectCount(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, session.getId())
                .eq(ChatMessage::getRole, "USER")
                .eq(ChatMessage::getContent, question)
                .lt(ChatMessage::getId, messageId));
        if (priorSame != null && priorSame > 0) {
            auditService.log("REPEAT_ASK", String.valueOf(session.getId()),
                    com.kb.module.rag.service.PromptBuilder.clip(question, 120));
            return;
        }
        List<ChatMessage> recent = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, session.getId())
                .eq(ChatMessage::getRole, "USER")
                .lt(ChatMessage::getId, messageId)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT 3"));
        for (ChatMessage prev : recent) {
            double sim = Math.max(
                    com.kb.common.util.TextSimilarity.jaccard(prev.getContent(), question),
                    com.kb.common.util.TextSimilarity.lcs(prev.getContent(), question));
            if (sim >= 0.6) {
                auditService.log("REPEAT_ASK_LIKELY", String.valueOf(session.getId()),
                        com.kb.module.rag.service.PromptBuilder.clip(question, 120));
                return;
            }
        }
    }

    private record CacheReplay(boolean hit, double topSim) {
    }

    /**
     * 命中语义缓存时回放答案与引用并结束本轮，返回 hit=true。
     * 未命中（或没有查询向量）返回 hit=false，topSim 用于后续 sendDone 展示缓存相似度。
     */
    private CacheReplay replayCachedAnswer(ChatSession session, KnowledgeBase kb, String question, float[] qv,
                                           SseEmitter emitter, AtomicBoolean cancelled, long t0,
                                           IntentRouter.Verdict verdict, long routerMs) throws Exception {
        if (!cacheEnabled || qv == null) {
            return new CacheReplay(false, -1);
        }
        CacheLookup lookup = lookupCache(kb.getId(), qv);
        CachedQA cached = lookup.qa();
        if (cached == null) {
            bumpCacheStat("miss");
            return new CacheReplay(false, lookup.topSim());
        }
        bumpCacheStat("hit");
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("sessionId", session.getId());
        meta.put("retrievalQuery", cached.getQuery());
        meta.put("kbName", kb.getName() == null ? "" : kb.getName());
        meta.put("cached", true);
        send(emitter, "meta", meta);
        // 一律按正文里真实出现的 [n] 反推：旧缓存里 usedRefs 可能存的是全量检索结果
        List<ChatDtos.Citation> cachedRefs = citedOnly(cached.getAnswer(), cached.getCitations());
        if (cachedRefs.isEmpty() && cached.getUsedRefs() != null) {
            cachedRefs = cached.getUsedRefs();
        }
        send(emitter, "citation", cachedRefs);
        StringBuilder replay = new StringBuilder();
        // 防线：历史缓存条目可能带有清洗逻辑升级前的重复句，回放前再折叠一次
        streamLocal(CitationParser.collapseDuplicateSentences(cached.getAnswer()), replay, emitter, cancelled, 200, 10L);
        String cachedTimings = null;
        try {
            cachedTimings = objectMapper.writeValueAsString(Map.of(
                    "rewriteMs", 0, "retrievalMs", 0, "firstTokenMs", 0,
                    "generateMs", 0, "totalMs", System.currentTimeMillis() - t0));
        } catch (Exception ignored) {
        }
        // 口径对齐：缓存与落库都只保留真正被引用的片段
        ChatMessage assistant = persistAssistant(session, cached.getAnswer(), cachedRefs, cachedTimings);
        finishSession(session, question);
        sendDone(emitter, assistant.getId(), session.getId(), true, lookup.topSim(), 0, false, false, false, null,
                0, routerMs, verdict.source(), 0, 0, 0, 0, System.currentTimeMillis() - t0, List.of());
        emitter.complete();
        return new CacheReplay(true, lookup.topSim());
    }

    private String lastRoute(List<ChatMessage> history) {
        int seen = 0;
        for (int i = history.size() - 1; i >= 0 && seen < 6; i--) {
            ChatMessage m = history.get(i);
            if (!"ASSISTANT".equals(m.getRole())) {
                continue;
            }
            seen++;
            String timings = m.getTimings();
            if (timings == null || timings.isBlank()) {
                continue;
            }
            try {
                if ("doc_search".equals(objectMapper.readTree(timings).path("router").asText(""))) {
                    return "doc_search";
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private String lastUserQuestion(List<ChatMessage> history) {
        for (int i = history.size() - 1; i >= 0; i--) {
            ChatMessage m = history.get(i);
            if ("USER".equals(m.getRole()) && m.getContent() != null && !m.getContent().isBlank()) {
                return m.getContent();
            }
        }
        return null;
    }

    /** 只有真正由客户端断开引发的异常才静默退出；LLM 侧的网络异常必须走脱敏提示 */
    private boolean isClientDisconnect(Exception e) {
        String msg = e.getMessage();
        if (msg != null) {
            String lower = msg.toLowerCase();
            if (lower.contains("connection reset") || lower.contains("broken pipe")
                    || lower.contains("connection was aborted")) {
                return true;
            }
        }
        return e instanceof java.net.SocketException;
    }

    /** 目录检索结果：docs 为命中文档，keyword 为实际生效的检索词（兜底后会与原口语不同） */
    private record DocMatches(List<KbDocument> docs, String keyword) {
    }

    /** 关键词查标题/文件名；整句搜不到时依次降级：去空格拼合 → 英文数字词元 */
    private DocMatches searchDocumentsByKeyword(Long kbId, String keyword) {
        List<KbDocument> hits = likeDocuments(kbId, keyword);
        if (!hits.isEmpty()) {
            return new DocMatches(hits, keyword);
        }
        String compact = keyword.replace(" ", "");
        if (!compact.equals(keyword)) {
            hits = likeDocuments(kbId, compact);
            if (!hits.isEmpty()) {
                return new DocMatches(hits, compact);
            }
        }
        Set<String> tokens = new LinkedHashSet<>();
        Matcher matcher = DOC_ASCII_TOKEN.matcher(keyword);
        while (matcher.find()) {
            tokens.add(matcher.group());
        }
        if (tokens.isEmpty()) {
            return new DocMatches(List.of(), keyword);
        }
        // 短词元只比标题：文件名带扩展名（.docx 里的 c）会造成大面积误命中
        hits = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .and(w -> {
                    int i = 0;
                    for (String token : tokens) {
                        if (i++ > 0) {
                            w.or();
                        }
                        w.like(KbDocument::getTitle, token);
                    }
                })
                .orderByDesc(KbDocument::getUpdateTime)
                .last("LIMIT " + DOC_ROUTE_LIST_LIMIT));
        return new DocMatches(hits, String.join(" ", tokens));
    }

    private List<KbDocument> likeDocuments(Long kbId, String keyword) {
        return documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .and(w -> w.like(KbDocument::getTitle, keyword).or().like(KbDocument::getFileName, keyword))
                .orderByDesc(KbDocument::getUpdateTime)
                .last("LIMIT " + DOC_ROUTE_LIST_LIMIT));
    }

    private RetrievalService.RetrievalResult retrieveWithin(
            long budgetMs, java.util.function.Supplier<RetrievalService.RetrievalResult> task) {
        if (budgetMs < 300) {
            log.warn("prepare budget exhausted before retrieval, generate without context");
            return emptyRetrieval();
        }
        try {
            return CompletableFuture.supplyAsync(task, retrievalExecutor)
                    .get(budgetMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("retrieval budget {}ms exceeded, generate without context", budgetMs);
            return emptyRetrieval();
        } catch (Exception e) {
            log.warn("retrieval failed, generate without context: {}", e.getMessage());
            return emptyRetrieval();
        }
    }

    private RetrievalService.RetrievalResult emptyRetrieval() {
        return new RetrievalService.RetrievalResult(List.of(), false, false, new RetrievalService.StageTimer());
    }

    private String catalogAnswer(Long kbId, String question) {
        String keyword = DocSearchRouter.extractKeyword(question);
        if (keyword.isBlank() || !DocSearchRouter.isUsableKeyword(keyword)) {
            return null;
        }
        List<KbDocument> matched;
        try {
            matched = searchDocumentsByKeyword(kbId, keyword).docs();
        } catch (Exception e) {
            return null;
        }
        if (matched.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder("没有检索到能直接回答该问题的正文片段，但知识库里有 ")
                .append(matched.size()).append(" 篇相关文档：");
        appendDocLines(sb, matched, matched.size());
        sb.append("\n\n需要我基于这些文档继续回答吗？");
        return sb.toString();
    }

    private List<KbDocument> listDocuments(Long kbId) {
        return documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .orderByDesc(KbDocument::getUpdateTime)
                .last("LIMIT " + DOC_ROUTE_LIST_LIMIT));
    }

    /**
     * 目录检索路由的完整应答：查库 → 本地拼装文档清单 → 推送 SSE → 落库。
     * 返回 true 表示已经处理完，调用方不再走 RAG。
     */
    private boolean answerDocSearch(ChatSession session, KnowledgeBase kb, String question,
                                    IntentRouter.Verdict verdict, SseEmitter emitter, AtomicBoolean cancelled,
                                    long t0, long routerMs) throws Exception {
        String keyword = verdict.keyword() == null ? "" : verdict.keyword();
        // 最后一道闸：检索词是口语整句就绝不查标题，整句退回 RAG 走切片检索
        if (!DocSearchRouter.isUsableKeyword(keyword)) {
            log.warn("doc search keyword rejected as spoken text, fallback to rag: [{}]", keyword);
            return false;
        }
        long tQuery = System.currentTimeMillis();
        List<KbDocument> matched;
        List<KbDocument> allDocs;
        int total;
        try {
            Long count = documentMapper.selectCount(new LambdaQueryWrapper<KbDocument>()
                    .eq(KbDocument::getKbId, kb.getId()));
            total = count == null ? 0 : count.intValue();
            if (keyword.isBlank()) {
                matched = listDocuments(kb.getId());
            } else {
                DocMatches result = searchDocumentsByKeyword(kb.getId(), keyword);
                matched = result.docs();
                // 话术里展示实际生效的检索词，避免把“说要学C”这种口语片段抛给用户
                keyword = result.keyword();
            }
            // 未命中时把库里现有文档一并列出，避免用户只得到一句"没有"而无从下手
            if (matched.isEmpty() && !keyword.isBlank()) {
                matched = List.of();
                allDocs = listDocuments(kb.getId());
            } else {
                allDocs = matched;
            }
        } catch (Exception e) {
            // 查库失败就退回正常 RAG，不能把用户的问题吞掉
            log.warn("doc search route failed, fallback to rag: {}", e.getMessage());
            return false;
        }
        long queryMs = System.currentTimeMillis() - tQuery;
        log.info("doc search route: kw={} matched={}/{} cost={}ms", keyword, matched.size(), total, queryMs);

        String text = composeDocSearchAnswer(keyword, matched, allDocs, total);
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("sessionId", session.getId());
        meta.put("retrievalQuery", question);
        meta.put("kbName", kb.getName() == null ? "" : kb.getName());
        meta.put("cached", false);
        meta.put("router", "doc_search");
        meta.put("routerSource", verdict.source());
        meta.put("routerMs", routerMs);
        send(emitter, "meta", meta);
        send(emitter, "citation", List.of());

        StringBuilder answer = new StringBuilder();
        streamLocal(text, answer, emitter, cancelled, 40, 6L);
        if (cancelled.get()) {
            return true;
        }

        String timingsJson = null;
        try {
            timingsJson = objectMapper.writeValueAsString(Map.of(
                    "rewriteMs", 0, "routerMs", routerMs, "routerSource", verdict.source(),
                    "retrievalMs", queryMs, "firstTokenMs", 0, "generateMs", 0,
                    "router", "doc_search",
                    "totalMs", System.currentTimeMillis() - t0));
        } catch (Exception ignored) {
        }
        ChatMessage assistant = persistAssistant(session, text, List.of(), timingsJson);
        finishSession(session, question);
        sendDone(emitter, assistant.getId(), session.getId(), false, -1, 0, false, matched.isEmpty(), false,
                null, 0, routerMs, verdict.source(), 0, queryMs, 0, 0, System.currentTimeMillis() - t0,
                matched.isEmpty() ? cachedSuggestions(kb.getId()) : List.of());
        return true;
    }

    /** 直接拼答案，不调大模型：目录检索是确定性查询，让模型复述只会多一层幻觉风险 */
    private String composeDocSearchAnswer(String keyword, List<KbDocument> matched,
                                          List<KbDocument> allDocs, int total) {
        StringBuilder sb = new StringBuilder();
        if (keyword.isBlank()) {
            if (total == 0) {
                return "当前知识库还没有上传任何文档。";
            }
            sb.append("当前知识库共 ").append(total).append(" 篇文档：");
            appendDocLines(sb, matched, total);
            return sb.toString();
        }

        if (!matched.isEmpty()) {
            sb.append("当前知识库中").append(matched.size() >= DOC_ROUTE_LIST_LIMIT ? "至少 " : "有 ")
                    .append(matched.size()).append(" 篇文档的标题或文件名包含「")
                    .append(keyword).append("」：");
            appendDocLines(sb, matched, matched.size());
            return sb.toString();
        }

        sb.append("当前知识库中没有标题或文件名包含「").append(keyword).append("」的文档。");
        if (total == 0) {
            sb.append("\n\n当前知识库还没有上传任何文档。");
            return sb.toString();
        }
        sb.append("\n\n当前知识库共 ").append(total).append(" 篇文档，可以核对一下：");
        appendDocLines(sb, allDocs, total);
        return sb.toString();
    }

    private void appendDocLines(StringBuilder sb, List<KbDocument> docs, int total) {
        if (docs.isEmpty()) {
            sb.append("\n\n（暂无文档）");
            return;
        }
        sb.append("\n\n");
        for (int i = 0; i < docs.size(); i++) {
            KbDocument doc = docs.get(i);
            sb.append(i + 1).append(". 《").append(docTitle(doc)).append("》");
            String status = docStatusText(doc);
            if (!status.isBlank()) {
                sb.append(" · ").append(status);
            }
            if (doc.getChunkCount() != null && doc.getChunkCount() > 0) {
                sb.append(" · ").append(doc.getChunkCount()).append(" 个分块");
            }
            sb.append('\n');
        }
        int listed = docs.size();
        if (total > listed) {
            sb.append("… 另有 ").append(total - listed).append(" 篇未列出\n");
        }
        // 末尾多余换行去掉
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') {
            sb.setLength(sb.length() - 1);
        }
    }

    private String docTitle(KbDocument doc) {
        String title = doc.getTitle();
        if (title != null && !title.isBlank()) {
            return title.trim();
        }
        String fileName = doc.getFileName();
        if (fileName == null || fileName.isBlank()) {
            return "未命名文档";
        }
        int idx = fileName.lastIndexOf('.');
        return idx > 0 ? fileName.substring(0, idx) : fileName;
    }

    private String docStatusText(KbDocument doc) {
        String status = doc.getParseStatus();
        if (status == null) {
            return "解析中";
        }
        return switch (status) {
            case "PARSED" -> "已解析";
            case "FAILED" -> "解析失败";
            case "TRUNCATED" -> "已截断";
            default -> "解析中";
        };
    }

    private void bumpCacheStat(String suffix) {
        try {
            redisTemplate.opsForValue().increment("kb:cache:stat:" + suffix);
        } catch (Exception e) {
            log.warn("cache stat failed: {}", e.getMessage());
        }
    }

    private record CacheLookup(CachedQA qa, double topSim) {}

    private CacheLookup lookupCache(Long kbId, float[] qv) {
        try {
            List<String> raw = redisTemplate.opsForList().range(CACHE_KEY_PREFIX + kbId, 0, -1);
            if (raw == null || raw.isEmpty()) {
                return new CacheLookup(null, 0);
            }
            CachedQA best = null;
            double bestSim = 0;
            double topSim = 0;
            for (String item : raw) {
                try {
                    CachedQA qa = objectMapper.readValue(item, CachedQA.class);
                    double sim = cosine(qv, qa.getVector());
                    if (sim > topSim) {
                        topSim = sim;
                    }
                    if (sim >= CACHE_SIM_THRESHOLD && sim > bestSim) {
                        bestSim = sim;
                        best = qa;
                    }
                } catch (Exception ignored) {
                }
            }
            return new CacheLookup(best, topSim);
        } catch (Exception e) {
            log.warn("qa cache lookup failed: {}", e.getMessage());
            return new CacheLookup(null, 0);
        }
    }

    private void writeCache(Long kbId, String query, float[] qv, List<ChatDtos.Citation> usedRefs, String answer) {
        try {
            CachedQA qa = new CachedQA();
            qa.setQuery(query);
            double[] vector = new double[qv.length];
            for (int i = 0; i < qv.length; i++) {
                vector[i] = qv[i];
            }
            qa.setVector(vector);
            qa.setCitations(usedRefs);
            qa.setUsedRefs(usedRefs);
            qa.setAnswer(answer);
            qa.setCreateTime(System.currentTimeMillis());
            String key = CACHE_KEY_PREFIX + kbId;
            redisTemplate.opsForList().rightPush(key, objectMapper.writeValueAsString(qa));
            redisTemplate.opsForList().trim(key, -CACHE_MAX_ENTRIES, -1);
            redisTemplate.expire(key, CACHE_TTL);
        } catch (Exception e) {
            log.warn("qa cache write failed: {}", e.getMessage());
        }
    }

    private double cosine(float[] a, double[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private ChatMessage persistAssistant(ChatSession session, String content, List<ChatDtos.Citation> used,
                                         String timingsJson) throws Exception {
        ChatMessage assistant = new ChatMessage();
        assistant.setSessionId(session.getId());
        assistant.setRole("ASSISTANT");
        assistant.setContent(content);
        assistant.setRefs(objectMapper.writeValueAsString(used));
        assistant.setTimings(timingsJson);
        assistant.setCreateTime(LocalDateTime.now());
        messageMapper.insert(assistant);
        return assistant;
    }

    private void finishSession(ChatSession session, String question) {
        if ("新对话".equals(session.getTitle()) || session.getTitle() == null) {
            String title = question.length() > 24 ? question.substring(0, 24) : question;
            session.setTitle(title);
        }
        session.setUpdateTime(LocalDateTime.now());
        sessionMapper.updateById(session);
    }

    private void sendDone(SseEmitter emitter, Long messageId, Long sessionId, boolean cached, double cacheTopSim, int citationFixed, boolean degraded, boolean noAnswer,
                          boolean rerankDegraded, RetrievalService.StageTimer stage,
                          long rewriteMs, long routerMs, String routerSource, long hydeMs,
                          long retrievalMs, long firstTokenMs, long generateMs, long totalMs,
                          List<String> suggestions) {
        Map<String, Object> timings = new LinkedHashMap<>();
        timings.put("rewriteMs", rewriteMs);
        timings.put("routerMs", routerMs);
        timings.put("routerSource", routerSource);
        timings.put("hydeMs", hydeMs);
        timings.put("retrievalMs", retrievalMs);
        if (stage != null) {
            timings.put("embedMs", stage.embedMs);
            timings.put("bm25Ms", stage.bm25Ms);
            timings.put("knnMs", stage.knnMs);
            timings.put("rerankMs", stage.rerankMs);
            timings.put("selfRagMs", stage.selfRagMs);
            timings.put("quoteMs", stage.quoteMs);
        }
        timings.put("firstTokenMs", firstTokenMs);
        timings.put("generateMs", generateMs);
        timings.put("totalMs", totalMs);
        Map<String, Object> done = new HashMap<>();
        done.put("messageId", messageId);
        done.put("sessionId", sessionId);
        done.put("cached", cached);
        done.put("cacheTopSim", Math.round(cacheTopSim * 1000.0) / 1000.0);
        done.put("citationFixed", citationFixed);
        done.put("degraded", degraded);
        done.put("noAnswer", noAnswer);
        done.put("suggestions", suggestions == null ? List.of() : suggestions);
        done.put("rerankDegraded", rerankDegraded);
        done.put("timings", timings);
        send(emitter, "done", done);
    }

    @Data
    public static class CachedQA {
        private String query;
        private double[] vector;
        private List<ChatDtos.Citation> citations;
        private List<ChatDtos.Citation> usedRefs;
        private String answer;
        private long createTime;
    }

    private void streamLocal(String text, StringBuilder answer, SseEmitter emitter, AtomicBoolean cancelled) throws Exception {
        streamLocal(text, answer, emitter, cancelled, 12, 20L);
    }

    private void streamLocal(String text, StringBuilder answer, SseEmitter emitter, AtomicBoolean cancelled, int step, long sleepMs) throws Exception {
        for (int i = 0; i < text.length(); i += step) {
            if (cancelled.get()) {
                break;
            }
            String piece = text.substring(i, Math.min(text.length(), i + step));
            answer.append(piece);
            send(emitter, "delta", Map.of("text", piece));
            Thread.sleep(sleepMs);
        }
    }

    private String localAnswer(List<SearchHit> hits) {
        if (hits.isEmpty()) {
            return "知识库中没有足够信息。当前也未配置 DEEPSEEK_API_KEY，无法调用大模型。";
        }
        StringBuilder sb = new StringBuilder("未配置 DEEPSEEK_API_KEY，以下为检索到的资料摘要：\n\n");
        for (SearchHit hit : hits) {
            sb.append('[').append(hit.getIndex()).append("] ")
                    .append(PromptBuilder.clip(hit.getContent(), 280)).append("\n\n");
        }
        return sb.toString();
    }

    private String recentHistory(List<ChatMessage> history) {
        StringBuilder hist = new StringBuilder();
        int from = historyStart(history, HISTORY_ROUNDS);
        for (int i = from; i < history.size(); i++) {
            hist.append(history.get(i).getRole()).append("：")
                    .append(PromptBuilder.clip(history.get(i).getContent(), 120)).append('\n');
        }
        return hist.toString();
    }

    private int plannerTimeout(String question) {
        if (question.length() <= 6 || question.matches(".*(那|这个|那个|它|上面|刚才|还有|继续|再|详细|展开).*")) {
            return 1500;
        }
        return 500;
    }

    private QueryPlanner.Plan awaitPlan(CompletableFuture<QueryPlanner.Plan> future, long timeoutMs, String question) {
        try {
            return future.get(Math.max(0, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            return new QueryPlanner.Plan(List.of(question), null);
        }
    }

    @org.springframework.beans.factory.annotation.Value("${kb.rag.self-rag-enabled:false}")
    private boolean selfRagEnabled;

    /** Self-RAG：资料是否足以回答，1.5 秒超时直接当"不足"处理，绝不允许拖慢主链路 */
    private boolean sufficient(String question, List<SearchHit> hits, ModelConfig config) {
        StringBuilder ctx = new StringBuilder();
        for (SearchHit hit : hits) {
            String body = hit.getContext() == null || hit.getContext().isBlank() ? hit.getContent() : hit.getContext();
            if (body == null) {
                continue;
            }
            int room = 900 - ctx.length();
            if (room <= 0) {
                break;
            }
            ctx.append(PromptBuilder.clip(body, Math.min(300, room))).append('\n');
        }
        if (ctx.length() == 0) {
            return false;
        }
        String answer = llmClient.complete(config.getChatModel(), List.of(
                Map.of("role", "system", "content", "只判断资料能否回答问题，只输出 true 或 false，不要解释。"),
                Map.of("role", "user", "content", "问题：" + question + "\n资料：\n" + ctx)), Duration.ofMillis(1500));
        return answer != null && answer.trim().toLowerCase().startsWith("true");
    }

    /** 二次检索用的补充查询词，同样 1.5 秒熔断 */
    private String followupQuery(String question, List<SearchHit> hits, ModelConfig config) {
        StringBuilder ctx = new StringBuilder();
        for (SearchHit hit : hits) {
            String body = hit.getContext() == null || hit.getContext().isBlank() ? hit.getContent() : hit.getContext();
            if (body == null) {
                continue;
            }
            int room = 600 - ctx.length();
            if (room <= 0) {
                break;
            }
            ctx.append(PromptBuilder.clip(body, Math.min(200, room))).append('\n');
        }
        String answer = llmClient.complete(config.getChatModel(), List.of(
                Map.of("role", "system", "content", "现有资料不足以回答问题。请给出一个能补充检索的关键词或短句，只输出一行，不超过 40 字，不要解释。"),
                Map.of("role", "user", "content", "问题：" + question + "\n现有资料：\n" + ctx)), Duration.ofMillis(1500));
        if (answer == null) {
            return null;
        }
        String q = answer.replace("\n", " ").trim();
        return q.length() < 2 || q.length() > 60 ? null : q;
    }

    /** 首轮结果与二次检索结果合并：按 chunkId 去重、按分数降序、重排引用序号 */
    private List<SearchHit> mergeHits(List<SearchHit> first, List<SearchHit> second, int cap) {
        Map<Long, SearchHit> byId = new LinkedHashMap<>();
        for (SearchHit hit : first) {
            byId.put(hit.getChunkId(), hit);
        }
        for (SearchHit hit : second) {
            SearchHit exist = byId.get(hit.getChunkId());
            double a = exist == null || exist.getScore() == null ? 0 : exist.getScore();
            double b = hit.getScore() == null ? 0 : hit.getScore();
            if (exist == null || b > a) {
                byId.put(hit.getChunkId(), hit);
            }
        }
        List<SearchHit> merged = new ArrayList<>(byId.values());
        merged.sort((x, y) -> Double.compare(
                y.getScore() == null ? 0 : y.getScore(),
                x.getScore() == null ? 0 : x.getScore()));
        if (merged.size() > cap) {
            merged = new ArrayList<>(merged.subList(0, cap));
        }
        int index = 1;
        for (SearchHit hit : merged) {
            hit.setIndex(index++);
        }
        return merged;
    }

    private List<SearchHit> summaryHits(KnowledgeBase kb, String question, List<SearchHit> fallback) {
        List<KbDocument> docs = documentMapper.selectList(
                new LambdaQueryWrapper<KbDocument>().eq(KbDocument::getKbId, kb.getId()));
        Long docId = null;
        String title = null;
        for (KbDocument doc : docs) {
            if (doc.getTitle() != null && !doc.getTitle().isBlank() && question.contains(doc.getTitle())) {
                docId = doc.getId();
                title = doc.getTitle();
                break;
            }
        }
        if (docId == null && !docs.isEmpty()) {
            KbDocument primary = docs.stream()
                    .max(Comparator.comparingInt(doc -> doc.getChunkCount() == null ? 0 : doc.getChunkCount()))
                    .orElse(null);
            if (primary != null) {
                docId = primary.getId();
                title = primary.getTitle();
            }
        }
        if (docId == null) {
            return fallback;
        }
        // 按 heading 取每个章节的首块，再在整篇上等距抽 6 段。
        // 不能直接 LIMIT 6：分块带上法规名后，前 6 个 heading 全落在第一部法规里，
        // 概述就变成"只介绍高等教育法"（金标第 11 条因此挂掉）。
        QueryWrapper<com.kb.module.ingestion.entity.KbChunk> wrapper = new QueryWrapper<>();
        wrapper.select("MIN(id) AS id").eq("document_id", docId)
                .groupBy("heading").orderByAsc("MIN(chunk_index)");
        List<Object> ids = chunkMapper.selectObjs(wrapper);
        if (ids == null || ids.isEmpty()) {
            return fallback;
        }
        List<Long> chunkIds = new ArrayList<>();
        int total = ids.size();
        int pick = Math.min(6, total);
        for (int i = 0; i < pick; i++) {
            Object id = ids.get((int) ((long) i * total / pick));
            if (id instanceof Number number) {
                chunkIds.add(number.longValue());
            }
        }
        if (chunkIds.isEmpty()) {
            return fallback;
        }
        List<com.kb.module.ingestion.entity.KbChunk> chunks = chunkMapper.selectBatchIds(chunkIds);
        if (chunks == null || chunks.size() < 3) {
            return fallback;
        }
        chunks.sort(Comparator.comparing(chunk -> chunk.getChunkIndex() == null ? 0 : chunk.getChunkIndex()));
        List<SearchHit> hits = new ArrayList<>();
        int index = 1;
        for (com.kb.module.ingestion.entity.KbChunk chunk : chunks) {
            SearchHit hit = new SearchHit();
            hit.setIndex(index++);
            hit.setChunkId(chunk.getId());
            hit.setDocumentId(docId);
            hit.setDocumentTitle(title);
            hit.setHeading(chunk.getHeading());
            hit.setContent(chunk.getContent());
            hits.add(hit);
        }
        log.info("summary mode: doc={} sections={}", title, hits.size());
        return hits;
    }

    private List<SearchHit> quoteHits(List<SearchHit> hits, List<QuoteExtractor.Quote> quotes) {
        Map<Integer, StringBuilder> byChunk = new LinkedHashMap<>();
        for (QuoteExtractor.Quote quote : quotes) {
            byChunk.computeIfAbsent(quote.chunk(), key -> new StringBuilder())
                    .append(quote.text()).append('\n');
        }
        List<SearchHit> out = new ArrayList<>();
        for (SearchHit hit : hits) {
            StringBuilder text = byChunk.get(hit.getIndex());
            if (text == null) {
                continue;
            }
            SearchHit copy = new SearchHit();
            copy.setIndex(hit.getIndex());
            copy.setChunkId(hit.getChunkId());
            copy.setKbId(hit.getKbId());
            copy.setDocumentId(hit.getDocumentId());
            copy.setDocumentTitle(hit.getDocumentTitle());
            copy.setPageNo(hit.getPageNo());
            copy.setHeading(hit.getHeading());
            copy.setScore(hit.getScore());
            copy.setContent(text.toString().trim());
            out.add(copy);
        }
        return out.isEmpty() ? hits : out;
    }

    private List<Map<String, String>> buildMessages(ModelConfig config, List<ChatMessage> history, String question,
                                                    List<SearchHit> hits, boolean summary,
                                                    boolean conservative, boolean brief) {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content",
                PromptBuilder.systemPrompt(hits, summary, conservative, brief)));
        int from = historyStart(history, HISTORY_ROUNDS);
        for (int i = from; i < history.size(); i++) {
            ChatMessage item = history.get(i);
            boolean isAssistant = "ASSISTANT".equals(item.getRole());
            messages.add(Map.of("role", isAssistant ? "assistant" : "user", "content",
                    com.kb.common.util.CitationParser.collapseDuplicateSentences(
                            PromptBuilder.clip(item.getContent(), isAssistant ? HISTORY_ASSISTANT_CLIP : HISTORY_USER_CLIP))));
        }
        messages.add(Map.of("role", "user", "content", question));
        return messages;
    }

    /** 追问场景下 KNN 也要用改写后的问句，否则拿"请详细说5点"去算向量，召回必然跑偏 */
    private float[] retrievalVector(float[] qv, String retrievalQuery, String question) {
        if (qv == null || retrievalQuery == null || retrievalQuery.equals(question)) {
            return qv;
        }
        try {
            float[] rv = embeddingClient.embedQuery(retrievalQuery);
            return rv != null ? rv : qv;
        } catch (Exception e) {
            log.warn("retrieval query embed failed: {}", e.getMessage());
            return qv;
        }
    }

    /** 从倒数第 rounds 个 USER 消息开始截取，保证上下文以用户提问开头 */
    private int historyStart(List<ChatMessage> history, int rounds) {
        int seen = 0;
        for (int i = history.size() - 1; i >= 0; i--) {
            if ("USER".equals(history.get(i).getRole()) && ++seen == rounds) {
                return i;
            }
        }
        return 0;
    }

    private record CitedResult(String answer, List<ChatDtos.Citation> used, int hallucinated, int weak) {}

    /** 按 answer 中出现的 [n] 角标筛出真正被引用的片段；没引用任何角标则返回空 */
    private List<ChatDtos.Citation> citedOnly(String answer, List<ChatDtos.Citation> citations) {
        if (citations == null || citations.isEmpty()) {
            return List.of();
        }
        Set<Integer> cited = new HashSet<>(CitationParser.parseIndexes(answer));
        if (cited.isEmpty()) {
            return List.of();
        }
        List<ChatDtos.Citation> out = new ArrayList<>();
        for (ChatDtos.Citation citation : citations) {
            if (citation.getIndex() != null && cited.contains(citation.getIndex())) {
                out.add(citation);
            }
        }
        return out;
    }

    private static final double WEAK_REF_THRESHOLD = 0.5;
    private static final Pattern CITE_MARKER = Pattern.compile("\\[(\\d{1,3})]");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[。！？!?；;\n])");
    private static final int HISTORY_ROUNDS = 3;
    private static final int HISTORY_USER_CLIP = 800;
    private static final int HISTORY_ASSISTANT_CLIP = 1500;

    private CitedResult filterCited(String answer, List<ChatDtos.Citation> citations) {
        List<Integer> indexes = CitationParser.parseIndexes(answer);
        if (indexes.isEmpty()) {
            // 正文没有任何角标：视为未引用任何片段，不能把检索结果当成引用下发
            return new CitedResult(answer, List.of(), 0, 0);
        }
        List<ChatDtos.Citation> used = new ArrayList<>();
        Map<Integer, ChatDtos.Citation> byIndex = new HashMap<>();
        for (ChatDtos.Citation citation : citations) {
            byIndex.putIfAbsent(citation.getIndex(), citation);
        }
        CitationParser.SanitizeResult result = CitationParser.sanitize(answer, byIndex.keySet());
        String fixed = result.answer();
        int hallucinated = result.removed();
        List<Integer> keptOrder = CitationParser.parseIndexes(fixed);
        Set<Integer> seen = new HashSet<>();
        int weakCount = 0;
        for (Integer idx : keptOrder) {
            ChatDtos.Citation citation = byIndex.get(idx);
            if (citation != null && seen.add(idx)) {
                // Weak reference: 用向量余弦相似度判定（RRF 分是排名分，量纲不同不可比）
                if (citation.getSimilarity() != null && citation.getSimilarity() < WEAK_REF_THRESHOLD) {
                    weakCount++;
                }
                used.add(citation);
            }
        }
        if (hallucinated > 0) {
            log.warn("hallucinated citations count={}, stripped from answer", hallucinated);
            auditService.log("CITE_HALLUCINATION", String.valueOf(hallucinated), indexes.toString());
        }
        if (weakCount > 0) {
            log.info("weak citations count={} (score < {})", weakCount, WEAK_REF_THRESHOLD);
            auditService.log("CITE_WEAK_REFERENCE", String.valueOf(weakCount), indexes.toString());
        }
        // 全弱引用信号：有引用但全部低于阈值——比"部分低分"更严重，说明检索完全没找到相关内容
        boolean allWeak = !used.isEmpty() && weakCount == used.size();
        if (allWeak) {
            auditService.log("CITE_ALL_WEAK", String.valueOf(used.size()), indexes.toString());
        }
        // 按相关度降序重排，并同步重编正文角标：卡片顺序、角标序号、正文三者必须一致
        if (used.size() > 1) {
            used.sort(Comparator.comparingDouble(this::citationScore).reversed());
        }
        Map<Integer, Integer> remap = new HashMap<>();
        boolean renumbered = false;
        for (int i = 0; i < used.size(); i++) {
            int oldIndex = used.get(i).getIndex();
            remap.put(oldIndex, i + 1);
            if (oldIndex != i + 1) {
                renumbered = true;
            }
            used.get(i).setIndex(i + 1);
        }
        if (renumbered) {
            fixed = remapMarkers(fixed, remap);
        }
        // 只返回正文真正引用过的 used：数量必须与角标一致，多了就是没被用到的检索碎片
        return new CitedResult(fixed, used, hallucinated, weakCount);
    }

    private double citationScore(ChatDtos.Citation citation) {
        if (citation.getScore() != null) {
            return citation.getScore();
        }
        return citation.getSimilarity() == null ? 0d : citation.getSimilarity();
    }

    /** 单次扫描替换角标，避免 [1]→[3]、[3]→[1] 这类互换时被顺序替换污染 */
    private String remapMarkers(String text, Map<Integer, Integer> remap) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        Matcher matcher = CITE_MARKER.matcher(text);
        StringBuffer sb = new StringBuffer(text.length());
        while (matcher.find()) {
            int oldIndex = Integer.parseInt(matcher.group(1));
            Integer newIndex = remap.get(oldIndex);
            matcher.appendReplacement(sb, "[" + (newIndex == null ? oldIndex : newIndex) + "]");
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /**
     * 依据最终回答给每个引用标注“主条款”：块内含多个条款（如 231/232/233/234 大块）时，
     * 让高亮锚定到答案真正依据的那一条，而不是块内首条——“故意伤害罪”答对了却高亮“故意杀人罪”即此问题。
     */
    private void markPrimaryArticles(String answer, List<ChatDtos.Citation> used) {
        if (answer == null || answer.isBlank() || used == null || used.isEmpty()) {
            return;
        }
        List<String> sentences = new ArrayList<>();
        for (String s : SENTENCE_SPLIT.split(answer, -1)) {
            sentences.add(s);
        }
        for (ChatDtos.Citation c : used) {
            if (c.getArticleRanges() == null || c.getArticleRanges().size() <= 1 || c.getIndex() == null) {
                continue;
            }
            StringBuilder citing = new StringBuilder();
            for (String s : sentences) {
                Matcher m = CITE_MARKER.matcher(s);
                while (m.find()) {
                    if (String.valueOf(c.getIndex()).equals(m.group(1))) {
                        citing.append(s).append('\n');
                        break;
                    }
                }
            }
            if (citing.length() == 0) {
                continue;
            }
            List<ArticleIndex.Range> ranges = new ArrayList<>();
            for (ChatDtos.ArticleRange r : c.getArticleRanges()) {
                ranges.add(new ArticleIndex.Range(r.getNo(), r.getStart(), r.getEnd()));
            }
            ArticleIndex.Range primary = ArticleIndex.selectPrimary(c.getContent(), ranges, citing.toString());
            if (primary != null) {
                for (ChatDtos.ArticleRange r : c.getArticleRanges()) {
                    boolean hit = primary.start() == r.getStart() && primary.end() == r.getEnd();
                    r.setPrimary(hit);
                }
            }
        }
    }

    /** 问句二元词组在前三个命中块里的覆盖率，用于区分「相关但没答案」和「完全无关」 */
    private static double keywordCoverage(String question, List<SearchHit> hits) {
        if (question == null || hits == null || hits.isEmpty()) {
            return 0;
        }
        String q = question.replaceAll("[\\s\\p{Punct}，。？！、；：“”‘’（）【】…—]", "");
        if (q.length() < 2) {
            return 0;
        }
        java.util.Set<String> grams = new LinkedHashSet<>();
        for (int i = 0; i + 1 < q.length(); i++) {
            grams.add(q.substring(i, i + 2));
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(3, hits.size()); i++) {
            SearchHit h = hits.get(i);
            String t = h.getContent() == null || h.getContent().isBlank() ? h.getContext() : h.getContent();
            if (t != null) {
                sb.append(t);
            }
        }
        if (sb.length() == 0) {
            return 0;
        }
        int found = 0;
        for (String gram : grams) {
            if (sb.indexOf(gram) >= 0) {
                found++;
            }
        }
        return Math.round(found * 100.0 / grams.size()) / 100.0;
    }

    private static String scrubInternal(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        // 替换而不是删除：删了会留下"但中无此类规定"这种断句
        String out = text.replace("【资料】", "原文").replace("知识库文档", "文档").replaceAll("【片段\\s*\\d+[^】]*】", "");
        // 模型常把角标单独甩到下一行（"…关系。\n[1][2]"），读起来像缺字；挪到句末标点之前
        out = out.replaceAll("([。！？；])[ \\t]*\\n[ \\t]*((?:\\[\\d{1,3}])+)[ \\t]*(?=\\n|$)", "$2$1");
        out = out.replaceAll("[ \\t]{2,}", " ").replaceAll("(?m)^[ \\t]*[，。；、]", "").trim();
        return out.isEmpty() ? text : out;
    }


    /**
     * 保守分支不产出引用句，引用卡只能显示块首，看着像"引用错了"。
     * 这里用答案里的实词去块内逐行定位，取命中最强的一行作为 quote；
     * 只能逐字取自原文，定位不到就留空（前端会退回块首），绝不拼接。
     */
    private static List<ChatDtos.Citation> fillQuotesFromAnswer(List<ChatDtos.Citation> list, String answer) {
        if (list == null || list.isEmpty() || answer == null || answer.isBlank()) {
            return list;
        }
        String plain = answer.replaceAll("\\[\\d+\\]", "");
        java.util.Set<String> terms = new java.util.LinkedHashSet<>();
        for (String seg : plain.split("[，。；：、！？\\s（）()\\[\\]\"“”]+")) {
            String t = seg.trim();
            for (int len = 2; len <= 4; len++) {
                for (int i = 0; i + len <= t.length() && terms.size() < 200; i++) {
                    String gram = t.substring(i, i + len);
                    if (gram.matches(".*\\d.*")) {
                        continue;
                    }
                    terms.add(gram);
                }
            }
        }
        if (terms.isEmpty()) {
            return list;
        }
        for (ChatDtos.Citation c : list) {
            if (c.getQuote() != null && !c.getQuote().isBlank()) {
                continue;
            }
            String content = c.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            String best = null;
            int bestScore = 0;
            for (String line : content.split("\\R")) {
                String l = line.trim();
                if (l.length() < 4 || l.length() > 80) {
                    continue;
                }
                int score = 0;
                for (String term : terms) {
                    if (l.contains(term)) {
                        score += term.length() - 1;
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = l;
                }
            }
            if (best != null && bestScore >= 4) {
                c.setQuote(best.length() > 60 ? best.substring(0, 60) : best);
            }
        }
        return list;
    }

    private List<ChatDtos.Citation> toCitations(List<SearchHit> hits, Map<Integer, String> evidence) {
        List<ChatDtos.Citation> list = new ArrayList<>();
        for (SearchHit hit : hits) {
            ChatDtos.Citation citation = new ChatDtos.Citation();
            citation.setIndex(hit.getIndex());
            citation.setChunkId(hit.getChunkId());
            citation.setDocumentId(hit.getDocumentId());
            citation.setDocumentTitle(hit.getDocumentTitle());
            citation.setPageNo(hit.getPageNo());
            citation.setHeading(hit.getHeading());
            citation.setScore(hit.getScore());
            citation.setSimilarity(hit.getSimilarity());
            if (evidence != null) {
                citation.setQuote(evidence.get(hit.getIndex()));
            }
            String content = hit.getContext() != null && !hit.getContext().isBlank()
                    ? hit.getContext() : hit.getContent();
            String clipped = PromptBuilder.clip(content, 900);
            citation.setContent(clipped);
            List<ArticleIndex.Range> ranges = ArticleIndex.parse(clipped);
            if (!ranges.isEmpty()) {
                List<ChatDtos.ArticleRange> articleRanges = new ArrayList<>();
                for (ArticleIndex.Range range : ranges) {
                    ChatDtos.ArticleRange item = new ChatDtos.ArticleRange();
                    item.setNo(range.no());
                    item.setStart(range.start());
                    item.setEnd(range.end());
                    articleRanges.add(item);
                }
                citation.setArticleRanges(articleRanges);
            }
            list.add(citation);
        }
        return list;
    }

    private ChatSession resolveSession(Long userId, ChatDtos.StreamRequest req, KnowledgeBase kb) {
        if (req.getSessionId() != null) {
            ChatSession session = mustOwn(req.getSessionId(), userId);
            if (!kb.getId().equals(session.getKbId())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "会话与知识库不匹配");
            }
            return session;
        }
        ChatSession session = new ChatSession();
        session.setUserId(userId);
        session.setKbId(kb.getId());
        session.setTitle("新对话");
        session.setDeleted(0);
        sessionMapper.insert(session);
        return session;
    }

    private ChatSession mustOwn(Long sessionId) {
        return mustOwn(sessionId, requireUser());
    }

    private ChatSession mustOwn(Long sessionId, Long userId) {
        ChatSession session = sessionMapper.selectById(sessionId);
        if (session == null || !userId.equals(session.getUserId())) {
            throw new BusinessException(ErrorCode.SESSION_NOT_FOUND);
        }
        return session;
    }

    private Long requireUser() {
        Long userId = SecurityContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    private void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(objectMapper.writeValueAsString(data)));
        } catch (Exception e) {
            throw new BusinessException(e.getMessage() == null ? "sse send failed" : e.getMessage());
        }
    }

    private ChatDtos.SessionVO toSessionVO(ChatSession session) {
        Map<Long, String> names = new HashMap<>();
        try {
            names.put(session.getKbId(), kbAccessService.mustGet(session.getKbId()).getName());
        } catch (Exception ignored) {
            names.put(session.getKbId(), "");
        }
        return toSessionVO(session, names);
    }

    private ChatDtos.SessionVO toSessionVO(ChatSession session, Map<Long, String> kbNames) {
        ChatDtos.SessionVO vo = new ChatDtos.SessionVO();
        vo.setId(session.getId());
        vo.setKbId(session.getKbId());
        vo.setTitle(session.getTitle());
        vo.setUpdateTime(session.getUpdateTime());
        vo.setKbName(kbNames.getOrDefault(session.getKbId(), ""));
        return vo;
    }

    private ChatDtos.MessageVO toMessageVO(ChatMessage row) {
        ChatDtos.MessageVO vo = new ChatDtos.MessageVO();
        vo.setId(row.getId());
        vo.setRole(row.getRole());
        // 历史消息 read-path 自愈：修复前入库的重复文本在返回时再折叠一次；
        // 拒答/无答案消息统一标准话术，且不返回引用区块（避免无关引用误导用户）
        boolean noAnswerRow = "ASSISTANT".equals(row.getRole())
                && com.kb.common.util.AnswerGuard.isNoAnswer(row.getContent());
        vo.setContent("ASSISTANT".equals(row.getRole())
                ? com.kb.common.util.AnswerGuard.standardize(
                        com.kb.common.util.CitationParser.collapseDuplicateSentences(row.getContent()))
                : row.getContent());
        vo.setRefs(noAnswerRow ? null : row.getRefs());
        vo.setTimings(row.getTimings());
        vo.setFeedback(row.getFeedback());
        vo.setReason(row.getFeedbackReason());
        vo.setNote(row.getFeedbackNote());
        vo.setCreateTime(row.getCreateTime());
        return vo;
    }
}
