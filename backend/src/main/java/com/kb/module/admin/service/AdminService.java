package com.kb.module.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kb.common.api.PageQuery;
import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.common.api.PageResult;
import com.kb.common.util.ChunkModels;
import com.kb.module.admin.entity.AuditLog;
import com.kb.module.admin.mapper.AuditLogMapper;
import com.kb.module.auth.mapper.UserMapper;
import com.kb.module.chat.dto.ChatDtos;
import com.kb.module.chat.entity.ChatMessage;
import com.kb.module.chat.entity.ChatSession;
import com.kb.module.chat.mapper.ChatMessageMapper;
import com.kb.module.chat.mapper.ChatSessionMapper;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.document.storage.FileStorageService;
import com.kb.module.ingestion.entity.KbChunk;
import com.kb.module.ingestion.mapper.KbChunkMapper;
import com.kb.module.ingestion.parser.ParserRegistry;
import com.kb.module.kb.entity.KnowledgeBase;
import com.kb.module.kb.mapper.KnowledgeBaseMapper;
import com.kb.module.rag.client.EmbeddingClient;
import com.kb.module.rag.dto.SearchHit;
import com.kb.module.rag.lucene.LuceneIndexService;
import com.kb.module.rag.service.RetrievalService;
import com.kb.common.util.TextChunker;
import com.kb.security.SecurityContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.lucene.analysis.cjk.CJKAnalyzer;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminService {

    private final UserMapper userMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final ChatSessionMapper sessionMapper;
    private final ChatMessageMapper messageMapper;
    private final AuditLogMapper auditLogMapper;
    private final com.kb.module.admin.mapper.QualityTrendMapper qualityTrendMapper;
    private final LuceneIndexService luceneIndexService;
    private final EmbeddingClient embeddingClient;
    private final RetrievalService retrievalService;
    private final FileStorageService fileStorageService;
    private final ParserRegistry parserRegistry;
    private final AuditService auditService;
    private final com.kb.module.rag.KbCacheEvictor cacheEvictor;
    private final com.kb.module.ingestion.service.IngestionService ingestionService;
    private final com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    private final org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    private final TextChunker textChunker = new TextChunker();

    /**
     * 质量趋势：近 N 天（1~30）每日问答量/赞/踩/弱引用/幻觉/追问。
     * 日期轴补零——无数据的天也出现 0，保证前端 X 轴与数据不错位。
     */
    public Map<String, Object> qualityTrend(int days) {
        int d = Math.max(1, Math.min(days, 30));
        LocalDate today = LocalDate.now();
        LocalDateTime from = today.minusDays(d - 1L).atStartOfDay();

        List<Map<String, Object>> answers = qualityTrendMapper.dailyAnswers(from);
        List<Map<String, Object>> feedback = qualityTrendMapper.dailyFeedback(from);
        List<Map<String, Object>> citeAudit = qualityTrendMapper.dailyCiteAudit(from);
        List<Map<String, Object>> repeatAudit = qualityTrendMapper.dailyRepeatAudit(from);

        List<String> labels = new ArrayList<>();
        List<Integer> answersSeries = new ArrayList<>();
        List<Integer> likes = new ArrayList<>();
        List<Integer> dislikes = new ArrayList<>();
        List<Integer> weak = new ArrayList<>();
        List<Integer> hallucination = new ArrayList<>();
        List<Integer> repeatAsk = new ArrayList<>();
        List<Integer> repeatLikely = new ArrayList<>();

        Map<LocalDate, Integer> answersMap = new HashMap<>();
        for (Map<String, Object> r : answers) {
            answersMap.put(toDate(r.get("d")), ((Number) r.get("c")).intValue());
        }
        Map<LocalDate, Integer> likeMap = new HashMap<>();
        Map<LocalDate, Integer> dislikeMap = new HashMap<>();
        for (Map<String, Object> r : feedback) {
            LocalDate day = toDate(r.get("d"));
            int c = ((Number) r.get("c")).intValue();
            if ("LIKE".equals(r.get("f"))) {
                likeMap.merge(day, c, Integer::sum);
            } else {
                dislikeMap.merge(day, c, Integer::sum);
            }
        }
        Map<LocalDate, Integer> weakMap = new HashMap<>();
        Map<LocalDate, Integer> hallMap = new HashMap<>();
        Map<LocalDate, Integer> repeatMap = new HashMap<>();
        Map<LocalDate, Integer> likelyMap = new HashMap<>();
        for (Map<String, Object> r : citeAudit) {
            LocalDate day = toDate(r.get("d"));
            int c = ((Number) r.get("c")).intValue();
            if ("CITE_WEAK_REFERENCE".equals(r.get("a"))) {
                weakMap.merge(day, c, Integer::sum);
            } else {
                hallMap.merge(day, c, Integer::sum);
            }
        }
        for (Map<String, Object> r : repeatAudit) {
            LocalDate day = toDate(r.get("d"));
            int c = ((Number) r.get("c")).intValue();
            if ("REPEAT_ASK".equals(r.get("a"))) {
                repeatMap.merge(day, c, Integer::sum);
            } else {
                likelyMap.merge(day, c, Integer::sum);
            }
        }

        for (int i = d - 1; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            labels.add(day.toString().substring(5)); // MM-dd
            answersSeries.add(answersMap.getOrDefault(day, 0));
            likes.add(likeMap.getOrDefault(day, 0));
            dislikes.add(dislikeMap.getOrDefault(day, 0));
            weak.add(weakMap.getOrDefault(day, 0));
            hallucination.add(hallMap.getOrDefault(day, 0));
            repeatAsk.add(repeatMap.getOrDefault(day, 0));
            repeatLikely.add(likelyMap.getOrDefault(day, 0));
        }

        Map<String, Object> series = new LinkedHashMap<>();
        series.put("answers", answersSeries);
        series.put("likes", likes);
        series.put("dislikes", dislikes);
        series.put("weak", weak);
        series.put("hallucination", hallucination);
        series.put("repeatAsk", repeatAsk);
        series.put("repeatLikely", repeatLikely);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("labels", labels);
        result.put("series", series);
        return result;
    }

    private LocalDate toDate(Object sqlDate) {
        if (sqlDate instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        if (sqlDate instanceof LocalDateTime dt) {
            return dt.toLocalDate();
        }
        if (sqlDate instanceof String str) {
            return LocalDate.parse(str.length() > 10 ? str.substring(0, 10) : str);
        }
        return LocalDate.now();
    }

    public Map<String, Object> stats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("userCount", userMapper.selectCount(null));
        // 统计口径：排除压测产生的 sec-* 测试库（会话/消息经两层子查询关联排除）
        String excludeSecKb = "SELECT id FROM kb_knowledge_base WHERE name LIKE 'sec-%'";
        String excludeSecSession = "SELECT id FROM kb_chat_session WHERE kb_id IN (" + excludeSecKb + ")";
        stats.put("kbCount", knowledgeBaseMapper.selectCount(
                new LambdaQueryWrapper<KnowledgeBase>().notLike(KnowledgeBase::getName, "sec-")));
        stats.put("docCount", documentMapper.selectCount(new LambdaQueryWrapper<KbDocument>()
                .notInSql(KbDocument::getKbId, excludeSecKb)));
        stats.put("chunkCount", chunkMapper.selectCount(new LambdaQueryWrapper<KbChunk>()
                .notInSql(KbChunk::getKbId, excludeSecKb)));
        stats.put("sessionCount", sessionMapper.selectCount(new LambdaQueryWrapper<ChatSession>()
                .notInSql(ChatSession::getKbId, excludeSecKb)));
        stats.put("messageCount", messageMapper.selectCount(new LambdaQueryWrapper<ChatMessage>()
                .notInSql(ChatMessage::getSessionId, excludeSecSession)));
        stats.put("likeCount", messageMapper.selectCount(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getFeedback, "LIKE")
                .notInSql(ChatMessage::getSessionId, excludeSecSession)));
        stats.put("dislikeCount", messageMapper.selectCount(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getFeedback, "DISLIKE")
                .notInSql(ChatMessage::getSessionId, excludeSecSession)));
        stats.put("indexDocs", luceneIndexService.numDocs());
        stats.put("embeddingReady", embeddingClient.available());
        try {
            long hit = statValue("kb:cache:stat:hit");
            long miss = statValue("kb:cache:stat:miss");
            stats.put("cacheHit", hit);
            stats.put("cacheMiss", miss);
            stats.put("cacheHitRate", (hit + miss) == 0 ? 0.0 : Math.round(hit * 1000.0 / (hit + miss)) / 10.0);
        } catch (Exception e) {
            stats.put("cacheHit", 0L);
            stats.put("cacheMiss", 0L);
            stats.put("cacheHitRate", 0.0);
        }
        stats.put("repeatAskCount", auditLogMapper.selectCount(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getAction, "REPEAT_ASK")));
        return stats;
    }

    private long statValue(String key) {
        String v = redisTemplate.opsForValue().get(key);
        return v == null ? 0L : Long.parseLong(v);
    }

    public Map<String, Object> citationStats() {
        List<ChatMessage> answers = messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getRole, "ASSISTANT")
                .isNotNull(ChatMessage::getRefs)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT 5000"));
        int citedAnswers = 0;
        int totalRefs = 0;
        for (ChatMessage msg : answers) {
            String refs = msg.getRefs();
            if (refs == null || refs.isBlank()) {
                continue;
            }
            try {
                com.fasterxml.jackson.databind.JsonNode arr = objectMapper.readTree(refs);
                if (arr.isArray() && arr.size() > 0) {
                    citedAnswers++;
                    totalRefs += arr.size();
                }
            } catch (Exception ignored) {
            }
        }
        int events = 0;
        int hallucinated = 0;
        for (AuditLog al : auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getAction, "CITE_HALLUCINATION"))) {
            try {
                hallucinated += Integer.parseInt(al.getTarget());
                events++;
            } catch (Exception ignored) {
            }
        }
        // 弱引用：被使用但检索相似度低于阈值（内容相关性不足）
        int weakEvents = 0;
        int weakRefs = 0;
        for (AuditLog al : auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getAction, "CITE_WEAK_REFERENCE"))) {
            try {
                weakRefs += Integer.parseInt(al.getTarget());
                weakEvents++;
            } catch (Exception ignored) {
            }
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("citedAnswers", citedAnswers);
        r.put("totalCitations", totalRefs);
        r.put("hallucinationEvents", events);
        r.put("hallucinatedCitations", hallucinated);
        r.put("accuracy", totalRefs == 0 ? null : Math.round((1 - hallucinated / (double) totalRefs) * 1000.0) / 10.0);
        r.put("weakReferenceEvents", weakEvents);
        r.put("weakReferences", weakRefs);
        return r;
    }

    public PageResult<AuditLog> logs(PageQuery query) {
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<AuditLog>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            wrapper.and(w -> w.like(AuditLog::getAction, kw)
                    .or().like(AuditLog::getTarget, kw)
                    .or().like(AuditLog::getDetail, kw));
        }
        Page<AuditLog> page = auditLogMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()),
                wrapper.orderByDesc(AuditLog::getId));
        return PageResult.of(page.getTotal(), page.getRecords());
    }

    public List<ChatDtos.FeedbackItem> feedback(String feedback, String reason) {
        LambdaQueryWrapper<ChatMessage> wrapper = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getRole, "ASSISTANT")
                .isNotNull(ChatMessage::getFeedback)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT 50");
        if (feedback != null && !feedback.isBlank()) {
            wrapper.eq(ChatMessage::getFeedback, feedback.trim().toUpperCase());
        }
        if (reason != null && !reason.isBlank()) {
            wrapper.eq(ChatMessage::getFeedbackReason, reason.trim().toUpperCase());
        }
        List<ChatDtos.FeedbackItem> list = new ArrayList<>();
        for (ChatMessage message : messageMapper.selectList(wrapper)) {
            ChatDtos.FeedbackItem item = new ChatDtos.FeedbackItem();
            item.setMessageId(message.getId());
            item.setSessionId(message.getSessionId());
            item.setAnswer(message.getContent());
            item.setFeedback(message.getFeedback());
            item.setReason(message.getFeedbackReason());
            item.setNote(message.getFeedbackNote());
            item.setCreateTime(message.getCreateTime());
            ChatMessage question = messageMapper.selectOne(new LambdaQueryWrapper<ChatMessage>()
                    .eq(ChatMessage::getSessionId, message.getSessionId())
                    .eq(ChatMessage::getRole, "USER")
                    .lt(ChatMessage::getId, message.getId())
                    .orderByDesc(ChatMessage::getId)
                    .last("LIMIT 1"));
            item.setQuestion(question == null ? "" : question.getContent());
            list.add(item);
        }
        return list;
    }

    /**
     * 点踩原因分布：用于后台统计哪类问题最突出，指导 Prompt/知识库优化。
     */
    public List<Map<String, Object>> feedbackReasons() {
        Map<String, Integer> counter = new LinkedHashMap<>();
        for (ChatMessage message : messageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getRole, "ASSISTANT")
                .eq(ChatMessage::getFeedback, "DISLIKE")
                .isNotNull(ChatMessage::getFeedbackReason))) {
            String reason = message.getFeedbackReason();
            counter.merge(reason, 1, Integer::sum);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        counter.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .forEach(e -> rows.add(Map.of("reason", e.getKey(), "count", e.getValue())));
        return rows;
    }

    public int reindex() {
        List<KbChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>().orderByAsc(KbChunk::getId));
        List<String> texts = chunks.stream().map(KbChunk::getContent).toList();
        List<float[]> vectors = embeddingClient.embed(texts);
        List<LuceneIndexService.IndexDoc> docs = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            KbChunk chunk = chunks.get(i);
            float[] vector = vectors != null && i < vectors.size() ? vectors.get(i) : null;
            docs.add(new LuceneIndexService.IndexDoc(
                    chunk.getId(), chunk.getKbId(), chunk.getDocumentId(),
                    chunk.getContent(), chunk.getHeading(), chunk.getPageNo(), vector));
        }
        try {
            luceneIndexService.rebuild(docs);
        } catch (Exception e) {
            throw new com.kb.common.exception.BusinessException("重建索引失败: " + e.getMessage());
        }
        docs.stream().map(LuceneIndexService.IndexDoc::kbId).distinct().forEach(cacheEvictor::evict);
        auditService.log("REINDEX", "all", "chunks=" + docs.size());
        return docs.size();
    }

    public Map<String, Object> feedbackToKb(Long messageId, Long kbId) {
        Long docId = ingestQa(messageId, kbId, SecurityContext.getUserId());
        return Map.of("documentId", docId);
    }

    /**
     * 单条问答对入库（批量写入 / 点赞自动沉淀共用）。返回新文档 id。
     * 可跳过场景（重复写入、无对应问题）抛 BusinessException，由调用方决定计数或入队列。
     */
    public Long ingestQa(Long messageId, Long kbId, Long uploaderId) {
        ChatMessage message = messageMapper.selectById(messageId);
        if (message == null || !"ASSISTANT".equals(message.getRole())) {
            throw new com.kb.common.exception.BusinessException(com.kb.common.api.ErrorCode.NOT_FOUND, "message not found");
        }
        ChatMessage question = messageMapper.selectOne(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, message.getSessionId())
                .eq(ChatMessage::getRole, "USER")
                .lt(ChatMessage::getId, message.getId())
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT 1"));
        if (question == null) {
            throw new com.kb.common.exception.BusinessException(com.kb.common.api.ErrorCode.BAD_REQUEST, "未找到对应问题");
        }
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null) {
            throw new com.kb.common.exception.BusinessException(com.kb.common.api.ErrorCode.KB_NOT_FOUND);
        }
        Long dup = auditLogMapper.selectCount(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getAction, "FB_TO_KB")
                .eq(AuditLog::getTarget, String.valueOf(messageId)));
        if (dup != null && dup > 0) {
            throw new com.kb.common.exception.BusinessException(com.kb.common.api.ErrorCode.BAD_REQUEST, "该回答已写入知识库");
        }
        com.kb.common.util.QaCleaner.Cleaned cleaned = com.kb.common.util.QaCleaner
                .clean(question.getContent(), message.getContent());
        if (!cleaned.valid()) {
            throw new com.kb.common.exception.BusinessException(
                    com.kb.common.api.ErrorCode.BAD_REQUEST, "该回答不适合入库：" + cleaned.rejectReason());
        }
        String content = cleaned.body();
        FileStorageService.FileUploadResult stored = fileStorageService.upload(
                "qa-verified-" + messageId + ".txt", content.getBytes(java.nio.charset.StandardCharsets.UTF_8), kbId);
        KbDocument document = new KbDocument();
        document.setKbId(kbId);
        document.setTitle(cleaned.title());
        document.setFileName(stored.fileName());
        document.setObjectName(stored.objectName());
        document.setFileSize(stored.size());
        document.setFileType(stored.extension());
        document.setUploaderId(uploaderId);
        document.setParseStatus("UPLOADED");
        document.setChunkCount(0);
        document.setDeleted(0);
        documentMapper.insert(document);
        ingestionService.ingestAsync(document.getId());
        auditService.log("FB_TO_KB", String.valueOf(messageId), "doc=" + document.getId() + ",kb=" + kbId);
        return document.getId();
    }

    /** 点赞答案自动沉淀（AI 审核通过后由 ChatService 异步调用）。 */
    public void autoIngestLikedAnswer(Long messageId, Long kbId, Long uploaderId) {
        Long dup = auditLogMapper.selectCount(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getAction, "FB_TO_KB")
                .eq(AuditLog::getTarget, String.valueOf(messageId)));
        if (dup != null && dup > 0) {
            return;
        }
        ingestQa(messageId, kbId, uploaderId);
    }

    public Map<String, Object> feedbackBatchToKb(List<Long> messageIds, Long kbId) {
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null) {
            throw new com.kb.common.exception.BusinessException(com.kb.common.api.ErrorCode.KB_NOT_FOUND);
        }
        int success = 0;
        int skipped = 0;
        List<String> errors = new ArrayList<>();
        for (Long messageId : messageIds) {
            try {
                ingestQa(messageId, kbId, SecurityContext.getUserId());
                success++;
            } catch (com.kb.common.exception.BusinessException e) {
                skipped++;
                errors.add("msg=" + messageId + ": " + e.getMessage());
            } catch (Exception e) {
                errors.add("msg=" + messageId + ": " + e.getMessage());
            }
        }
        return Map.of("success", success, "skipped", skipped, "errors", errors);
    }

    public Map<String, Object> experiment(Long kbId) {
        Map<String, Object> report = doExperiment(kbId);
        String saveError = saveExperimentFile(kbId, report);
        if (saveError != null) {
            report.put("saveWarning", "实验已完成，但报告保存失败：" + saveError);
        }
        return report;
    }

    private Map<String, Object> doExperiment(Long kbId) {
        List<KbChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getKbId, kbId)
                .last("LIMIT 40"));
        List<Qa> labeled = loadLabeledQa(kbId);
        boolean labeledMode = !labeled.isEmpty();
        List<Qa> qas = labeledMode ? labeled : buildQa(chunks);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (qas.isEmpty()) {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("kbId", kbId);
            report.put("sampleSize", 0);
            report.put("rows", rows);
            report.put("note", labeledMode ? "" : "该知识库还没有分块，请先上传并完成解析");
            return report;
        }
        rows.addAll(chunkExperiments(kbId, qas));
        PresetVectors preset = presetVectors(qas);
        List<float[]> qvs = preset.vectors();
        long missingVec = qvs.stream().filter(java.util.Objects::isNull).count();
        rows.add(runLive("检索策略", "BM25", kbId, qas, qvs, 5, false, false));
        rows.add(runLive("检索策略", "KNN+BM25 RRF", kbId, qas, qvs, 5, true, false));
        rows.add(runLive("top_k", "top_3", kbId, qas, qvs, 3, true, false));
        rows.add(runLive("top_k", "top_5", kbId, qas, qvs, 5, true, false));
        rows.add(runLive("top_k", "top_10", kbId, qas, qvs, 10, true, false));
        rows.add(runLive("重排", "rerank_off", kbId, qas, qvs, 5, true, false));
        rows.add(runLive("重排", "rerank_on", kbId, qas, qvs, 5, true, true));
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("kbId", kbId);
        report.put("sampleSize", qas.size());
        report.put("embeddingReady", preset.failedReason() == null && embeddingClient.available());
        if (preset.failedReason() != null) {
            report.put("warning", "向量生成失败（" + preset.failedReason()
                    + "），KNN 与重排组已退化为纯 BM25，本次对比结论不可用");
        }
        report.put("rows", rows);
        report.put("note", labeledMode
                ? "使用 eval/qa_set.json 人工标注样本，命中标准为标注关键词，共 " + qas.size() + " 题。"
                        + "latencyMs 为该组样本顺序执行的总耗时（非单题均值），所有组使用同一批样本。"
                : "自动用分块中的关键词作为命中标准（非人工标注）。在 eval/qa_set.json 添加标注题可升级为真实评测。"
                        + "latencyMs 为该组样本顺序执行的总耗时（非单题均值），所有组使用同一批样本。"
                        + "配置 SILICONFLOW_API_KEY 后 KNN/重排才有区分度。");
        auditService.log("EXPERIMENT", String.valueOf(kbId), "samples=" + qas.size());
        return report;
    }

    @Value("${experiment.dir:D:/knowledge-assistant/eval/experiments}")
    private String experimentDir;

    private String saveExperimentFile(Long kbId, Map<String, Object> report) {
        try {
            KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
            String kbName = kb == null ? String.valueOf(kbId) : kb.getName();
            String safeName = kbName.replaceAll("[\\/:*?\"<>|]", "-");
            String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
            String fileName = safeName + "-运行实验-" + stamp + ".txt";
            StringBuilder sb = new StringBuilder();
            sb.append("知识库：").append(kbName).append('\n');
            sb.append("运行时间：").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append('\n');
            sb.append("样本数：").append(report.get("sampleSize")).append('\n');
            sb.append("向量检索：").append(Boolean.TRUE.equals(report.get("embeddingReady")) ? "已启用" : "未启用（仅 BM25）").append('\n');
            sb.append("耗时口径：latencyMs 为该组全部问法顺序执行的总耗时（含检索与生成，未分段）；")
              .append("问答侧为分段统计（retrieval_ms/gen_ms），两者口径不同。\n");
            Object note = report.get("note");
            if (note != null && !note.toString().isEmpty()) {
                sb.append("说明：").append(note).append('\n');
            }
            Object warning = report.get("warning");
            if (warning != null && !warning.toString().isEmpty()) {
                sb.append("警告：").append(warning).append('\n');
            }
            sb.append('\n').append("组别\t方案\t命中率%\t耗时ms\t备注").append('\n');
            Object rowsObj = report.get("rows");
            if (rowsObj instanceof List<?> rows) {
                for (Object o : rows) {
                    if (o instanceof Map<?, ?> r) {
                        sb.append(r.get("group")).append('\t')
                                .append(r.get("name")).append('\t')
                                .append(r.get("hitRate")).append('\t')
                                .append(r.get("latencyMs")).append('\t')
                                .append(r.get("remark") == null ? "" : r.get("remark")).append('\n');
                    }
                }
            }
            List<Map<?, ?>> rowMaps = new ArrayList<>();
            Object allRows = report.get("rows");
            if (allRows instanceof List<?> rows) {
                for (Object o : rows) {
                    if (o instanceof Map<?, ?> r) {
                        rowMaps.add(r);
                    }
                }
            }
            List<String> conclusions = new ArrayList<>();
            Map<?, ?> bestHit = null;
            Map<?, ?> bestLat = null;
            Map<?, ?> baseline = null;
            double bestHitV = -1;
            double bestLatV = Double.MAX_VALUE;
            for (Map<?, ?> r : rowMaps) {
                double hit = Double.parseDouble(String.valueOf(r.get("hitRate")));
                double lat = Double.parseDouble(String.valueOf(r.get("latencyMs")));
                if (hit > bestHitV) {
                    bestHitV = hit;
                    bestHit = r;
                }
                if (lat < bestLatV) {
                    bestLatV = lat;
                    bestLat = r;
                }
                if ("BM25".equals(r.get("group")) && baseline == null) {
                    baseline = r;
                }
            }
            if (bestHit != null) {
                conclusions.add("最优命中率组：" + bestHit.get("name") + "（" + bestHit.get("hitRate") + "%）");
            }
            if (bestLat != null) {
                conclusions.add("耗时最优组：" + bestLat.get("name") + "（" + bestLat.get("latencyMs") + "ms）");
            }
            if (baseline != null) {
                double baseHit = Double.parseDouble(String.valueOf(baseline.get("hitRate")));
                Map<?, ?> bestDelta = null;
                double bestDeltaV = -Double.MAX_VALUE;
                for (Map<?, ?> r : rowMaps) {
                    if (r == baseline) {
                        continue;
                    }
                    double d = Double.parseDouble(String.valueOf(r.get("hitRate"))) - baseHit;
                    if (d > bestDeltaV) {
                        bestDeltaV = d;
                        bestDelta = r;
                    }
                }
                if (bestDelta != null) {
                    conclusions.add("相对基线（BM25 " + baseHit + "%）改善最多：" + bestDelta.get("name")
                            + "（命中率 " + (bestDeltaV >= 0 ? "+" : "") + Math.round(bestDeltaV * 10) / 10.0 + "pp）");
                }
            }
            if (!conclusions.isEmpty()) {
                sb.append('\n');
                for (String c : conclusions) {
                    sb.append("结论：").append(c).append('\n');
                }
                report.put("conclusions", conclusions);
            }
            Path dir = Path.of(experimentDir);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(fileName), sb.toString(), StandardCharsets.UTF_8);
            auditService.log("EXPERIMENT_SAVE", String.valueOf(kbId), fileName);
            return null;
        } catch (Exception e) {
            log.error("save experiment file failed, kbId={}", kbId, e);
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    public List<Map<String, Object>> experimentHistory() {
        List<Map<String, Object>> list = new ArrayList<>();
        try {
            Path dir = Path.of(experimentDir);
            if (!Files.isDirectory(dir)) {
                return list;
            }
            try (var stream = Files.list(dir)) {
                stream.filter(f -> f.getFileName().toString().endsWith(".txt"))
                        .sorted(Comparator.comparing((Path f) -> f.getFileName().toString()).reversed())
                        .forEach(f -> {
                            try {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("name", f.getFileName().toString());
                                m.put("size", Files.size(f));
                                m.put("modified", LocalDateTime.ofInstant(
                                        Files.getLastModifiedTime(f).toInstant(), ZoneId.systemDefault())
                                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
                                list.add(m);
                            } catch (Exception ignored) {
                            }
                        });
            }
        } catch (Exception e) {
            log.warn("experiment history failed: {}", e.getMessage());
        }
        return list;
    }

    /** 实验文件名唯一入口：字符黑名单 + 规范化后必须仍落在实验目录内（防 Windows 盘符相对路径逃逸） */
    private Path resolveExperimentFile(String name) {
        if (name == null || name.isBlank() || name.contains("..")
                || name.contains("/") || name.contains("\\") || name.contains(":")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "invalid file name");
        }
        Path dir = Path.of(experimentDir).toAbsolutePath().normalize();
        Path file = dir.resolve(name).normalize();
        if (!file.startsWith(dir)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "invalid file name");
        }
        return file;
    }

    public void experimentDelete(String name) {
        Path file = resolveExperimentFile(name);
        try {
            Files.deleteIfExists(file);
        } catch (Exception e) {
            log.error("delete experiment file failed: {}", name, e);
            throw new BusinessException(ErrorCode.BAD_REQUEST, "delete failed");
        }
    }

    public String experimentContent(String name) {
        Path f = resolveExperimentFile(name);
        try {
            if (!Files.exists(f)) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "file not found");
            }
            return Files.readString(f, StandardCharsets.UTF_8);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("read experiment file failed: {}", name, e);
            throw new BusinessException(ErrorCode.BAD_REQUEST, "read failed");
        }
    }

    public byte[] experimentDownload(String name) {
        Path f = resolveExperimentFile(name);
        try {
            if (!Files.exists(f)) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "file not found");
            }
            return Files.readAllBytes(f);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("download experiment file failed: {}", name, e);
            throw new BusinessException(ErrorCode.BAD_REQUEST, "download failed");
        }
    }

    private List<Map<String, Object>> chunkExperiments(Long kbId, List<Qa> qas) {
        List<String> corpus = loadCorpus(kbId);
        List<Map<String, Object>> rows = new ArrayList<>();
        if (corpus.isEmpty()) {
            rows.add(row("分块", "缺少原文", 0, 0, "无法从 MinIO 读取文档"));
            return rows;
        }
        for (int size : new int[]{300, 500, 800}) {
            rows.add(runMemory("分块大小", "chunk_" + size, corpus, qas, size, 80));
        }
        for (int overlap : new int[]{0, 40, 80}) {
            rows.add(runMemory("overlap", "overlap_" + overlap, corpus, qas, 500, overlap));
        }
        return rows;
    }

    private Map<String, Object> runMemory(String group, String name, List<String> corpus, List<Qa> qas, int size, int overlap) {
        long start = System.currentTimeMillis();
        int hit = 0;
        try (ByteBuffersDirectory directory = new ByteBuffersDirectory();
             CJKAnalyzer indexAnalyzer = new CJKAnalyzer();
             CJKAnalyzer searchAnalyzer = new CJKAnalyzer()) {
            IndexWriterConfig config = new IndexWriterConfig(indexAnalyzer);
            config.setSimilarity(new BM25Similarity());
            try (IndexWriter writer = new IndexWriter(directory, config)) {
                for (String text : corpus) {
                    for (ChunkModels.ChunkPiece piece : textChunker.chunk(
                            List.of(new ChunkModels.ChunkSource(text, null, null)), size, overlap)) {
                        org.apache.lucene.document.Document doc = new org.apache.lucene.document.Document();
                        doc.add(new StringField("id", String.valueOf(piece.content().hashCode()), Field.Store.NO));
                        doc.add(new TextField("content", piece.content(), Field.Store.YES));
                        writer.addDocument(doc);
                    }
                }
                writer.commit();
            }
            try (DirectoryReader reader = DirectoryReader.open(directory)) {
                IndexSearcher searcher = new IndexSearcher(reader);
                searcher.setSimilarity(new BM25Similarity());
                QueryParser parser = new QueryParser("content", searchAnalyzer);
                for (Qa qa : qas) {
                    TopDocs top = searcher.search(parser.parse(QueryParser.escape(qa.question())), 3);
                    if (contains(searcher, top, qa.keyword())) {
                        hit++;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("memory experiment {} failed: {}", name, e.getMessage());
            return row(group, name, 0, System.currentTimeMillis() - start, e.getMessage());
        }
        long cost = System.currentTimeMillis() - start;
        return row(group, name, rate(hit, qas.size()), cost, "in-memory BM25");
    }

    private boolean contains(IndexSearcher searcher, TopDocs top, String keyword) throws Exception {
        if (top.scoreDocs == null) {
            return false;
        }
        for (ScoreDoc scoreDoc : top.scoreDocs) {
            String content = searcher.storedFields().document(scoreDoc.doc).get("content");
            if (content != null && content.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private record PresetVectors(List<float[]> vectors, String failedReason) {}

    private PresetVectors presetVectors(List<Qa> qas) {
        List<float[]> qvs = new ArrayList<>();
        for (int i = 0; i < qas.size(); i++) {
            qvs.add(null);
        }
        if (qas.isEmpty() || !embeddingClient.available()) {
            return new PresetVectors(qvs, null);
        }
        try {
            List<float[]> vectors = embeddingClient.embed(qas.stream().map(Qa::question).toList());
            boolean partial = vectors == null || vectors.size() < qas.size()
                    || vectors.stream().anyMatch(java.util.Objects::isNull);
            if (vectors != null) {
                for (int i = 0; i < qvs.size() && i < vectors.size(); i++) {
                    qvs.set(i, vectors.get(i));
                }
            }
            return new PresetVectors(qvs, partial ? "部分题目向量生成失败，KNN 组结果可能偏差" : null);
        } catch (Exception e) {
            log.error("batch embed for experiment failed, KNN/rerank will degrade to BM25", e);
            return new PresetVectors(qvs, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private Map<String, Object> runLive(String group, String name, Long kbId, List<Qa> qas, List<float[]> qvs, int top, boolean vector, boolean rerank) {
        long start = System.currentTimeMillis();
        int hit = 0;
        int vectorRecall = 0;
        int vectorCandidates = 0;
        for (int i = 0; i < qas.size(); i++) {
            Qa qa = qas.get(i);
            float[] qv = qvs.get(i);
            List<SearchHit> hits = retrievalService.search(kbId, qa.question(), 20, 60, top, vector, rerank, qv);
            for (SearchHit item : hits) {
                if (item.getContent() != null && item.getContent().contains(qa.keyword())) {
                    hit++;
                    break;
                }
            }
            if (vector && qv != null) {
                vectorCandidates++;
                try {
                    List<LuceneIndexService.LuceneHit> knn = luceneIndexService.searchKnn(kbId, qv, top);
                    boolean knnHit = knn.stream().anyMatch(h -> h.content() != null && h.content().contains(qa.keyword()));
                    if (knnHit) {
                        vectorRecall++;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        StringBuilder remark = new StringBuilder();
        if (vector) {
            long missing = qvs.stream().filter(java.util.Objects::isNull).count();
            if (!embeddingClient.available()) {
                remark.append("无 Embedding Key，KNN 未生效");
            } else if (missing > 0) {
                remark.append(missing).append("/").append(qas.size()).append(" 题向量缺失，这些题退化为 BM25");
            }
            if (name.contains("KNN")) {
                if (remark.length() > 0) {
                    remark.append("；");
                }
                remark.append("向量召回 ").append(vectorRecall).append("/").append(vectorCandidates).append(" 题");
            }
        }
        if (rerank) {
            if (!embeddingClient.available()) {
                remark = new StringBuilder("无 Rerank Key，保持 RRF 顺序");
            } else if (remark.isEmpty()) {
                remark = new StringBuilder("rerank 已生效");
            }
        }
        return row(group, name, rate(hit, qas.size()), System.currentTimeMillis() - start, remark.toString());
    }

    private List<String> loadCorpus(Long kbId) {
        List<KbDocument> documents = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .eq(KbDocument::getParseStatus, "PARSED")
                .last("LIMIT 5"));
        List<String> corpus = new ArrayList<>();
        for (KbDocument document : documents) {
            try {
                byte[] bytes = fileStorageService.download(document.getObjectName());
                StringBuilder buf = new StringBuilder();
                for (ChunkModels.ChunkSource source : parserRegistry.parse(document.getFileType(), bytes, document.getFileName())) {
                    buf.append(source.text()).append('\n');
                }
                if (!buf.isEmpty()) {
                    corpus.add(buf.toString());
                }
            } catch (Exception e) {
                log.warn("skip doc {} in experiment: {}", document.getId(), e.getMessage());
            }
        }
        return corpus;
    }

    private List<Qa> loadLabeledQa(Long kbId) {
        for (String path : List.of("../eval/qa_set.json", "eval/qa_set.json")) {
            java.io.File f = new java.io.File(path);
            if (!f.exists()) {
                continue;
            }
            try {
                com.fasterxml.jackson.databind.JsonNode arr = objectMapper.readTree(f);
                List<Qa> qas = new ArrayList<>();
                for (com.fasterxml.jackson.databind.JsonNode node : arr) {
                    if (!node.path("kbId").canConvertToLong() || node.path("kbId").asLong() != kbId) {
                        continue;
                    }
                    String q = node.path("question").asText("");
                    String k = node.path("keyword").asText("");
                    if (!q.isBlank() && !k.isBlank()) {
                        qas.add(new Qa(q.trim(), k.trim()));
                    }
                    if (qas.size() >= 50) {
                        break;
                    }
                }
                return qas;
            } catch (Exception e) {
                // 文件存在但解析失败：绝不降级成自动样本，否则实验口径被无声改变
                log.error("load qa_set.json failed, path={}", path, e);
                throw new BusinessException(ErrorCode.BAD_REQUEST, "人工标注语料加载失败，请检查 qa_set.json");
            }
        }
        return List.of();
    }

    private List<Qa> buildQa(List<KbChunk> chunks) {
        List<Qa> qas = new ArrayList<>();
        for (KbChunk chunk : chunks) {
            String keyword = keyword(chunk.getContent());
            if (keyword.length() < 2) {
                continue;
            }
            String question = chunk.getHeading() != null && !chunk.getHeading().isBlank()
                    ? chunk.getHeading()
                    : keyword;
            qas.add(new Qa(question, keyword));
            if (qas.size() >= 50) {
                break;
            }
        }
        return qas;
    }

    private String keyword(String content) {
        if (content == null) {
            return "";
        }
        String compact = content.replaceAll("\\s+", "");
        if (compact.length() <= 4) {
            return compact;
        }
        int start = Math.min(6, compact.length() / 4);
        int end = Math.min(compact.length(), start + 6);
        return compact.substring(start, end);
    }

    private double rate(int hit, int total) {
        if (total == 0) {
            return 0;
        }
        return Math.round(hit * 1000.0 / total) / 10.0;
    }

    private Map<String, Object> row(String group, String name, double hitRate, long latencyMs, String remark) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("group", group);
        row.put("name", name);
        row.put("hitRate", hitRate);
        row.put("latencyMs", latencyMs);
        row.put("remark", remark);
        return row;
    }

    private record Qa(String question, String keyword) {}
}
