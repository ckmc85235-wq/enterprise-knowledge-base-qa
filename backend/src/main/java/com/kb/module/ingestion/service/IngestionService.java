package com.kb.module.ingestion.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kb.common.util.BoilerplateCleaner;
import com.kb.common.util.ChunkModels;
import com.kb.common.util.TextChunker;
import com.kb.module.admin.entity.ModelConfig;
import com.kb.module.admin.service.ModelConfigService;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.document.storage.FileStorageService;
import com.kb.module.ingestion.entity.KbChunk;
import com.kb.module.ingestion.entity.ParseLog;
import com.kb.module.ingestion.mapper.KbChunkMapper;
import com.kb.module.ingestion.mapper.ParseLogMapper;
import com.kb.module.ingestion.parser.ParserRegistry;
import com.kb.module.rag.KbCacheEvictor;
import com.kb.module.rag.client.EmbeddingClient;
import com.kb.module.rag.lucene.LuceneIndexService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class IngestionService {

    private static final int MAX_PIECES = 2000;

    private final KbDocumentMapper documentMapper;
    private final com.kb.module.kb.mapper.KnowledgeBaseMapper knowledgeBaseMapper;
    private final FileStorageService fileStorageService;
    private final ParserRegistry parserRegistry;
    private final TextChunker textChunker = new TextChunker();
    private final ChunkStoreService chunkStoreService;
    private final KbChunkMapper chunkMapper;
    private final EmbeddingClient embeddingClient;
    private final LuceneIndexService luceneIndexService;
    private final ModelConfigService modelConfigService;
    private final ParseLogMapper parseLogMapper;
    private final KbCacheEvictor cacheEvictor;

    @Async("ingestionExecutor")
    public void ingestAsync(Long documentId) {
        ingest(documentId);
    }

    public void ingest(Long documentId) {
        ingest(documentId, 0);
    }

    public void ingest(Long documentId, long extraParseMs) {
        KbDocument document = documentMapper.selectById(documentId);
        if (document == null) {
            return;
        }
        cacheEvictor.evict(document.getKbId());
        long t0 = System.currentTimeMillis();
        long downloadMs = 0, parseMs = 0, chunkMs = 0, embedMs = 0, storeDbMs = 0, storeIndexMs = 0;
        int chunkCount = 0;
        try {
            document.setParseStatus("PARSING");
            document.setParseError(null);
            documentMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbDocument>()
                    .eq(KbDocument::getId, documentId)
                    .set(KbDocument::getParseStatus, "PARSING")
                    .set(KbDocument::getParseError, null)
                    .set(KbDocument::getUpdateTime, java.time.LocalDateTime.now()));

            long t = System.currentTimeMillis();
            byte[] bytes = fileStorageService.download(document.getObjectName());
            downloadMs = System.currentTimeMillis() - t;

            t = System.currentTimeMillis();
            List<ChunkModels.ChunkSource> parsedSources = parserRegistry.parse(
                    document.getFileType(), bytes, document.getFileName());
            List<ChunkModels.ChunkSource> sources = new ArrayList<>(parsedSources.size());
            for (ChunkModels.ChunkSource s : parsedSources) {
                sources.add(new ChunkModels.ChunkSource(
                        BoilerplateCleaner.clean(s.text()), s.pageNo(), s.heading()));
            }
            parseMs = System.currentTimeMillis() - t + extraParseMs;

            t = System.currentTimeMillis();
            ModelConfig config = modelConfigService.current();
            int chunkSize = config.getChunkSize() == null ? 500 : config.getChunkSize();
            int overlap = config.getChunkOverlap() == null ? 80 : config.getChunkOverlap();
            List<ChunkModels.ChunkPiece> pieces = textChunker.chunk(sources, chunkSize, overlap, MAX_PIECES + 1);
            chunkMs = System.currentTimeMillis() - t;

            if (pieces.isEmpty()) {
                markFailed(documentId, "未解析出可用文本（扫描件 PDF 不在支持范围）");
                luceneIndexService.deleteDocument(documentId);
                saveParseLog(document, "FAILED", downloadMs, parseMs, chunkMs, embedMs, storeDbMs, storeIndexMs,
                        System.currentTimeMillis() - t0, 0, "未解析出可用文本（扫描件 PDF 不在支持范围）");
                return;
            }
            int totalPieces = pieces.size();
            boolean truncated = totalPieces > MAX_PIECES;
            if (truncated) {
                log.warn("document {} truncated chunks {} -> {}", documentId, totalPieces, MAX_PIECES);
                pieces = pieces.subList(0, MAX_PIECES);
            }
            t = System.currentTimeMillis();
            List<float[]> vectors = embeddingClient.embed(pieces.stream().map(ChunkModels.ChunkPiece::content).toList());
            embedMs = System.currentTimeMillis() - t;

            String degraded = null;
            if (vectors == null) {
                degraded = "embedding 调用失败，本篇未写入向量（当前为纯 BM25 检索），可重新解析";
            } else {
                long missing = vectors.stream().filter(java.util.Objects::isNull).count();
                if (missing > 0) {
                    degraded = missing + "/" + pieces.size() + " 个分块向量写入失败，可重新解析";
                }
            }

            t = System.currentTimeMillis();
            // 复核：解析期间文档/库可能被删除（删除与长耗时解析存在竞态），
            // 不复核的话后写会把已删文档的分块和索引整批写回，敏感内容将重新可检索
            KbDocument alive = documentMapper.selectById(documentId);
            if (alive == null || knowledgeBaseMapper.selectById(document.getKbId()) == null) {
                log.warn("document {} (kb {}) removed during ingestion, abort before store",
                        documentId, document.getKbId());
                luceneIndexService.deleteDocument(documentId);
                return;
            }

            List<KbChunk> saved = chunkStoreService.replace(document, pieces);
            storeDbMs = System.currentTimeMillis() - t;

            t = System.currentTimeMillis();
            List<LuceneIndexService.IndexDoc> indexDocs = new ArrayList<>();
            for (int i = 0; i < saved.size(); i++) {
                KbChunk chunk = saved.get(i);
                float[] vector = vectors != null && i < vectors.size() ? vectors.get(i) : null;
                indexDocs.add(new LuceneIndexService.IndexDoc(
                        chunk.getId(), chunk.getKbId(), chunk.getDocumentId(),
                        chunk.getContent(), chunk.getHeading(), chunk.getPageNo(), vector));
            }
            luceneIndexService.replaceDocument(documentId, indexDocs);
            storeIndexMs = System.currentTimeMillis() - t;
            chunkCount = saved.size();

            String finalStatus = truncated ? "TRUNCATED" : "PARSED";
            String finalError = truncated
                    ? "分块超过 2000，后半未入库，可重新解析" + (degraded != null ? "；" + degraded : "")
                    : degraded;
            documentMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbDocument>()
                    .eq(KbDocument::getId, documentId)
                    .set(KbDocument::getParseStatus, finalStatus)
                    .set(KbDocument::getParseError, finalError)
                    .set(KbDocument::getChunkCount, saved.size())
                    .set(KbDocument::getUpdateTime, java.time.LocalDateTime.now()));
            log.info("ingested document {} chunks={}", documentId, saved.size());
            saveParseLog(document, truncated ? "TRUNCATED" : "PARSED", downloadMs, parseMs, chunkMs, embedMs,
                    storeDbMs, storeIndexMs, System.currentTimeMillis() - t0, chunkCount, degraded);
        } catch (Exception e) {
            log.error("ingest failed, documentId={}", documentId, e);
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            markFailed(documentId, message);
            saveParseLog(document, "FAILED", downloadMs, parseMs, chunkMs, embedMs, storeDbMs, storeIndexMs,
                    System.currentTimeMillis() - t0, chunkCount, message);
            healIndex(document);
        }
    }

    private void saveParseLog(KbDocument document, String status, long downloadMs, long parseMs, long chunkMs,
                              long embedMs, long storeDbMs, long storeIndexMs, long totalMs, int chunkCount,
                              String errorMessage) {
        try {
            ParseLog parseLog = new ParseLog();
            parseLog.setDocumentId(document.getId());
            parseLog.setKbId(document.getKbId());
            parseLog.setStatus(status);
            parseLog.setDownloadMs(downloadMs);
            parseLog.setParseMs(parseMs);
            parseLog.setChunkMs(chunkMs);
            parseLog.setEmbedMs(embedMs);
            parseLog.setStoreDbMs(storeDbMs);
            parseLog.setStoreIndexMs(storeIndexMs);
            parseLog.setTotalMs(totalMs);
            parseLog.setChunkCount(chunkCount);
            parseLog.setErrorMessage(errorMessage != null && errorMessage.length() > 1000
                    ? errorMessage.substring(0, 1000) : errorMessage);
            parseLog.setCreateTime(java.time.LocalDateTime.now());
            parseLogMapper.insert(parseLog);
            parseLogMapper.delete(new LambdaQueryWrapper<ParseLog>()
                    .lt(ParseLog::getCreateTime, java.time.LocalDateTime.now().minusDays(90)));
        } catch (Exception e) {
            log.warn("save parse log failed, documentId={}", document.getId(), e);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resetStuckParsing() {
        // 仅适用于单实例部署：多实例同时启动会把其他节点正在解析的文档误标为 FAILED
        List<KbDocument> stuck = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getParseStatus, "PARSING"));
        log.info("resetStuckParsing executed: {} PARSING document(s) found at startup", stuck.size());
        for (KbDocument document : stuck) {
            document.setParseStatus("FAILED");
            document.setParseError("解析中断，请重新解析");
            documentMapper.updateById(document);
            log.warn("reset stuck parsing document {}", document.getId());
        }
        // PENDING 是"已入库但还没轮到执行"，重启后队列已丢，直接重新入队（不会覆盖任何进行中的工作）
        List<KbDocument> queued = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getParseStatus, "PENDING"));
        for (KbDocument document : queued) {
            log.info("requeue pending document {}", document.getId());
            ingestAsync(document.getId());
        }
    }

    private void healIndex(KbDocument document) {
        if (document == null || document.getId() == null) {
            return;
        }
        try {
            List<KbChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                    .eq(KbChunk::getDocumentId, document.getId())
                    .orderByAsc(KbChunk::getChunkIndex));
            if (chunks.isEmpty()) {
                luceneIndexService.deleteDocument(document.getId());
                return;
            }
            List<float[]> vectors = embeddingClient.embed(chunks.stream().map(KbChunk::getContent).toList());
            List<LuceneIndexService.IndexDoc> docs = new ArrayList<>();
            boolean missing = vectors == null || vectors.size() < chunks.size();
            for (int i = 0; i < chunks.size(); i++) {
                KbChunk chunk = chunks.get(i);
                float[] vector = vectors != null && i < vectors.size() ? vectors.get(i) : null;
                if (vector == null) {
                    missing = true;
                }
                docs.add(new LuceneIndexService.IndexDoc(
                        chunk.getId(), chunk.getKbId(), chunk.getDocumentId(),
                        chunk.getContent(), chunk.getHeading(), chunk.getPageNo(), vector));
            }
            luceneIndexService.replaceDocument(document.getId(), docs);
            if (missing) {
                markPendingReindex(document.getId());
            }
            log.warn("reindexed document {} from db chunks={} vectors={}", document.getId(), docs.size(), !missing);
        } catch (Exception e) {
            log.error("reindex after ingest failure failed, documentId={}", document.getId(), e);
        }
    }

    private void markPendingReindex(Long documentId) {
        KbDocument current = documentMapper.selectById(documentId);
        if (current == null) {
            return;
        }
        String mark = "向量未写入，待重建索引";
        String err = current.getParseError();
        if (err != null && err.contains(mark)) {
            return;
        }
        String merged = err == null || err.isBlank() ? mark : err + "；" + mark;
        current.setParseError(merged.length() > 500 ? merged.substring(0, 500) : merged);
        documentMapper.updateById(current);
        log.warn("document {} vectors missing, pending reindex", documentId);
    }

    private void markFailed(Long documentId, String message) {
        KbDocument document = documentMapper.selectById(documentId);
        if (document == null) {
            return;
        }
        document.setParseStatus("FAILED");
        document.setParseError(message != null && message.length() > 500 ? message.substring(0, 500) : message);
        documentMapper.updateById(document);
    }
}
