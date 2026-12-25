package com.kb.module.rag.service;

import lombok.extern.slf4j.Slf4j;
import com.kb.common.util.RrfFusion;
import com.kb.module.admin.entity.ModelConfig;
import com.kb.module.admin.service.ModelConfigService;
import com.kb.module.document.entity.KbDocument;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.ingestion.entity.KbChunk;
import com.kb.module.rag.client.EmbeddingClient;
import com.kb.module.rag.client.RerankClient;
import com.kb.module.rag.dto.SearchHit;
import com.kb.module.rag.lucene.LuceneIndexService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class RetrievalService {

    private final LuceneIndexService luceneIndexService;
    private final EmbeddingClient embeddingClient;
    private final RerankClient rerankClient;
    private final ModelConfigService modelConfigService;
    private final KbDocumentMapper documentMapper;
    private final com.kb.module.ingestion.mapper.KbChunkMapper chunkMapper;

    public List<SearchHit> retrieve(Long kbId, String query) {
        return retrieve(kbId, query, null);
    }

    public record RetrievalResult(List<SearchHit> hits, boolean rerankDegraded, boolean rerankApplied, StageTimer timings) {}

    public static class StageTimer {
        public long embedMs;
        public long bm25Ms;
        public long knnMs;
        public long rerankMs;
        public long selfRagMs;
        public long quoteMs;
    }

    /** 重排生效时的相关性下限（重排分为 0~1；RRF 分仅 0.01~0.03，降级时不可套用） */
    private static final double RERANK_MIN_SCORE = 0.1;

    private List<SearchHit> dropLowRelevance(List<SearchHit> hits, double min) {
        if (hits.isEmpty()) {
            return hits;
        }
        int pass = 0;
        for (SearchHit hit : hits) {
            if (hit.getScore() != null && hit.getScore() >= min) {
                pass++;
            }
        }
        // 召回不丰富时不能只给 1 条：至少保留 3 条上下文，模型才有材料把问题答完整
        int keep = Math.max(pass, Math.min(3, hits.size()));
        return new ArrayList<>(hits.subList(0, keep));
    }

    public List<SearchHit> retrieve(Long kbId, String query, float[] presetVector) {
        return retrieveWithFlags(kbId, query, presetVector).hits();
    }

    public RetrievalResult retrieveWithFlags(Long kbId, String query, float[] presetVector) {
        ModelConfig config = modelConfigService.current();
        int each = clamp(config.getRetrieveTopK(), 5, 50, 20);
        int fusionKeep = clamp(config.getRerankTopN(), 1, 20, 10);
        int promptN = clamp(config.getPromptTopN(), 1, 10, 5);
        boolean rerank = config.getEnableRerank() != null && config.getEnableRerank() == 1;
        int rrfK = clamp(config.getRrfK(), 1, 200, 60);
        boolean[] rerankDegraded = new boolean[1];
        StageTimer timer = new StageTimer();
        List<SearchHit> hits = search(kbId, query, each, rrfK, fusionKeep, true, rerank, presetVector, rerankDegraded, timer);
        List<SearchHit> fallback = hits;
        if (rerank && !rerankDegraded[0]) {
            hits = dropLowRelevance(hits, RERANK_MIN_SCORE);
        }
        hits = dedupeAndFilter(hits);
        hits = cutLowScores(hits);
        if (hits.isEmpty() && !fallback.isEmpty()) {
            // 过滤/去重把结果清空时兜底：至少留 2 条最相关的上下文，避免模型无资料可依
            hits = new ArrayList<>(fallback.subList(0, Math.min(2, fallback.size())));
        }
        hits = DiversitySelector.softCap(hits, promptN, 2);
        boolean rerankApplied = rerank && !rerankDegraded[0];
        expandContext(hits);
        return new RetrievalResult(hits, rerankDegraded[0], rerankApplied, timer);
    }

    @jakarta.annotation.Resource(name = "retrievalExecutor")
    private java.util.concurrent.Executor retrievalExecutor;

    private record QueryResult(List<List<String>> rankings,
                               Map<Long, LuceneIndexService.LuceneHit> hits,
                               long embedMs, long bm25Ms, long knnMs) {}

    /** 关闭后只走 BM25，用于消融实验与排查"向量到底贡献了什么" */
    @org.springframework.beans.factory.annotation.Value("${kb.rag.vector-enabled:true}")
    private boolean vectorEnabled = true;

    /** 单路查询：embed + BM25 + KNN，供多查询并发调用 */
    private QueryResult searchOne(Long kbId, String query, int eachTop) {
        long e0 = System.currentTimeMillis();
        float[] vector = null;
        if (vectorEnabled) {
            try {
                vector = embeddingClient.embedQuery(query);
            } catch (Exception e) {
                log.warn("multi-query embed failed: {}", e.getMessage());
            }
        }
        long embedMs = System.currentTimeMillis() - e0;

        long b0 = System.currentTimeMillis();
        List<LuceneIndexService.LuceneHit> bm25 = luceneIndexService.searchBm25(kbId, query, eachTop);
        long bm25Ms = System.currentTimeMillis() - b0;

        List<LuceneIndexService.LuceneHit> knn = List.of();
        long knnMs = 0;
        if (vector != null) {
            long k0 = System.currentTimeMillis();
            knn = luceneIndexService.searchKnn(kbId, vector, eachTop);
            knnMs = System.currentTimeMillis() - k0;
        }

        List<List<String>> rankings = new ArrayList<>();
        Map<Long, LuceneIndexService.LuceneHit> byId = new HashMap<>();
        List<String> bm25Ids = new ArrayList<>();
        for (LuceneIndexService.LuceneHit hit : bm25) {
            bm25Ids.add(String.valueOf(hit.chunkId()));
            byId.putIfAbsent(hit.chunkId(), hit);
        }
        List<String> knnIds = new ArrayList<>();
        for (LuceneIndexService.LuceneHit hit : knn) {
            knnIds.add(String.valueOf(hit.chunkId()));
            byId.putIfAbsent(hit.chunkId(), hit);
        }
        if (!bm25Ids.isEmpty()) {
            rankings.add(bm25Ids);
        }
        if (!knnIds.isEmpty()) {
            rankings.add(knnIds);
        }
        return new QueryResult(rankings, byId, embedMs, bm25Ms, knnMs);
    }

    /**
     * 多查询检索：N 路并发召回 → 一次 RRF 融合 → 截断到 fusionKeep → 用【用户原问题】重排一次。
     * 任一路失败自动忽略；全部失败时返回空结果，由调用方回退单查询。
     */
    public RetrievalResult multiQueryRetrieve(Long kbId, String rerankQuery, List<String> queries) {
        ModelConfig config = modelConfigService.current();
        int each = clamp(config.getRetrieveTopK(), 5, 50, 20);
        int fusionKeep = clamp(config.getRerankTopN(), 1, 20, 10);
        int promptN = clamp(config.getPromptTopN(), 1, 10, 5);
        boolean rerank = config.getEnableRerank() != null && config.getEnableRerank() == 1;
        int rrfK = clamp(config.getRrfK(), 1, 200, 60);
        StageTimer timer = new StageTimer();

        List<String> qs = new ArrayList<>();
        if (queries != null) {
            for (String q : queries) {
                if (q != null && !q.isBlank() && !qs.contains(q.trim())) {
                    qs.add(q.trim());
                }
                if (qs.size() >= 4) {
                    break;
                }
            }
        }
        if (qs.isEmpty()) {
            qs.add(rerankQuery);
        }

        List<java.util.concurrent.CompletableFuture<QueryResult>> futures = new ArrayList<>();
        for (String q : qs) {
            futures.add(java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> searchOne(kbId, q, each), retrievalExecutor));
        }

        List<List<String>> rankings = new ArrayList<>();
        Map<Long, LuceneIndexService.LuceneHit> byId = new HashMap<>();
        for (java.util.concurrent.CompletableFuture<QueryResult> future : futures) {
            try {
                QueryResult result = future.get(8, java.util.concurrent.TimeUnit.SECONDS);
                // 并发分支：取最大值近似墙钟耗时，累加会虚高
                timer.embedMs = Math.max(timer.embedMs, result.embedMs());
                timer.bm25Ms = Math.max(timer.bm25Ms, result.bm25Ms());
                timer.knnMs = Math.max(timer.knnMs, result.knnMs());
                rankings.addAll(result.rankings());
                result.hits().forEach(byId::putIfAbsent);
            } catch (Exception e) {
                log.warn("multi-query branch failed: {}", e.getMessage());
            }
        }
        if (byId.isEmpty() || rankings.isEmpty()) {
            return new RetrievalResult(List.of(), false, false, timer);
        }

        List<SearchHit> hits = new ArrayList<>();
        for (RrfFusion.Fused fused : RrfFusion.fuse(rankings, rrfK, fusionKeep)) {
            LuceneIndexService.LuceneHit raw = byId.get(Long.parseLong(fused.id()));
            if (raw != null) {
                hits.add(toHit(raw, fused.score()));
            }
        }

        boolean[] rerankDegraded = new boolean[1];
        if (rerank && hits.size() > 1) {
            long tRerank = System.currentTimeMillis();
            // 关键：用用户原问题打分，扩展词只负责多找路子
            hits = applyRerank(rerankQuery, hits, fusionKeep, rerankDegraded);
            timer.rerankMs += System.currentTimeMillis() - tRerank;
        }

        List<SearchHit> fallback = hits;
        boolean rerankApplied = rerank && !rerankDegraded[0];
        if (rerankApplied) {
            hits = dropLowRelevance(hits, RERANK_MIN_SCORE);
        }
        hits = dedupeAndFilter(hits);
        hits = cutLowScores(hits);
        if (hits.isEmpty() && !fallback.isEmpty()) {
            hits = new ArrayList<>(fallback.subList(0, Math.min(2, fallback.size())));
        }
        hits = DiversitySelector.softCap(hits, promptN, 2);
        fillTitles(hits);
        expandContext(hits);
        assignIndexes(hits);
        return new RetrievalResult(hits, rerankDegraded[0], rerankApplied, timer);
    }

    private void assignIndexes(List<SearchHit> hits) {
        int index = 1;
        for (SearchHit hit : hits) {
            hit.setIndex(index++);
        }
    }

    /**
     * 检索结果价值过滤与去重：
     * ① 丢弃标题碎片（字数 ≤ 24 的目录/标题分块——无实质内容，还挤占引用位）；
     * ② 同文档内相邻/重叠分块去重——分块 overlap 使同一章命中多次（如"第二十五章"连出 3 条），
     *    按分数降序保留首条，与已保留内容归一化后互含（前 60 字命中）的后续命中丢弃。
     * 只动检索结果序，不改分块数据本身。
     */
    /** 调试端点用：对检索结果应用同样的过滤与去重 */
    public List<SearchHit> dedupeForDebug(List<SearchHit> hits) {
        return dedupeAndFilter(hits);
    }

    private List<SearchHit> dedupeAndFilter(List<SearchHit> hits) {
        List<SearchHit> kept = new ArrayList<>();
        // 存归一化全文（非截断）：overlap 分块的特征是"后块开头 ⊂ 前块尾部"（重叠区在前块尾部=后块头部）。
        List<String> keptNormFull = new ArrayList<>();
        for (SearchHit hit : hits) {
            String raw = hit.getContent() == null ? "" : hit.getContent();
            String norm = raw.replaceAll("\\s+", "");
            if (norm.length() <= 24) {
                continue;
            }
            boolean dup = false;
            for (String prevFull : keptNormFull) {
                if (overlapDuplicate(prevFull, norm)) {
                    dup = true;
                    break;
                }
            }
            if (dup) {
                continue;
            }
            kept.add(hit);
            keptNormFull.add(norm);
        }
        return kept;
    }

    /** 渐进前缀探针长度：最小 20 字（低于此不判重叠，防误删）；命中任一档即判重叠 */
    private static final int[] OVERLAP_PROBES = {20, 40, 60};
    /** 前块尾部检测窗口：覆盖常见 overlap 上限，窗口化避免常见短语在全文误中 */
    private static final int TAIL_WINDOW = 200;

    /**
     * overlap 重叠判定（方案 C，与 chunk_overlap 配置解耦）：
     * 后块开头的渐进前缀（20/40/60 字）是否出现在前块尾部 200 字窗口内——
     * overlap=20/40/60/80 任意配置均可命中，无需知晓具体 overlap 值。
     * 另含短块整体包含判定（后块整体 ⊂ 前块）。
     */
    static boolean overlapDuplicate(String prevFull, String next) {
        if (prevFull == null || next == null || prevFull.isEmpty() || next.isEmpty()) {
            return false;
        }
        String tail = prevFull.length() > TAIL_WINDOW
                ? prevFull.substring(prevFull.length() - TAIL_WINDOW)
                : prevFull;
        for (int len : OVERLAP_PROBES) {
            if (next.length() < len) {
                break; // 后块比最短探针还短，交给整体包含判定
            }
            String probe = next.substring(0, len);
            if (tail.contains(probe)) {
                return true;
            }
        }
        // 短块整体包含：后块整体 ⊂ 前块
        return next.length() <= prevFull.length() && prevFull.contains(next);
    }

    public List<SearchHit> search(Long kbId, String query, int eachTop, int rrfK, int limit, boolean useVector, boolean rerank) {
        return search(kbId, query, eachTop, rrfK, limit, useVector, rerank, null);
    }

    private static final int MAX_HITS_PER_DOC = 2;

    public List<SearchHit> search(Long kbId, String query, int eachTop, int rrfK, int limit, boolean useVector, boolean rerank, float[] presetVector) {
        return search(kbId, query, eachTop, rrfK, limit, useVector, rerank, presetVector, new boolean[1]);
    }

    public List<SearchHit> search(Long kbId, String query, int eachTop, int rrfK, int limit, boolean useVector, boolean rerank, float[] presetVector, boolean[] rerankDegraded) {
        return search(kbId, query, eachTop, rrfK, limit, useVector, rerank, presetVector, rerankDegraded, null);
    }

    public List<SearchHit> search(Long kbId, String query, int eachTop, int rrfK, int limit, boolean useVector, boolean rerank,
                                  float[] presetVector, boolean[] rerankDegraded, StageTimer timer) {
        // 读取侧再夹一次：配置表可能被手工改过，或旧数据绕过写入校验
        eachTop = Math.max(1, Math.min(eachTop, 50));
        limit = Math.max(1, Math.min(limit, 50));
        rrfK = Math.max(1, Math.min(rrfK, 200));
        long tBm25 = System.currentTimeMillis();
        List<LuceneIndexService.LuceneHit> bm25 = luceneIndexService.searchBm25(kbId, query, eachTop);
        if (timer != null) {
            timer.bm25Ms += System.currentTimeMillis() - tBm25;
        }
        List<LuceneIndexService.LuceneHit> knn = List.of();
        if (useVector && vectorEnabled) {
            long tEmbed = System.currentTimeMillis();
            float[] vector = presetVector != null ? presetVector : embeddingClient.embedQuery(query);
            if (timer != null && presetVector == null) {
                timer.embedMs += System.currentTimeMillis() - tEmbed;
            }
            if (vector != null) {
                long tKnn = System.currentTimeMillis();
                knn = luceneIndexService.searchKnn(kbId, vector, eachTop);
                if (timer != null) {
                    timer.knnMs += System.currentTimeMillis() - tKnn;
                }
            }
        }
        List<String> bm25Ids = bm25.stream().map(h -> String.valueOf(h.chunkId())).toList();
        List<String> knnIds = knn.stream().map(h -> String.valueOf(h.chunkId())).toList();
        List<List<String>> rankings = new ArrayList<>();
        if (!bm25Ids.isEmpty()) {
            rankings.add(bm25Ids);
        }
        if (!knnIds.isEmpty()) {
            rankings.add(knnIds);
        }
        Map<Long, LuceneIndexService.LuceneHit> byId = new HashMap<>();
        for (LuceneIndexService.LuceneHit hit : bm25) {
            byId.put(hit.chunkId(), hit);
        }
        for (LuceneIndexService.LuceneHit hit : knn) {
            byId.putIfAbsent(hit.chunkId(), hit);
        }
        // Lucene COSINE 的 score 是 (1 + cos) / 2，反解回余弦值；同块多路命中取最大
        Map<Long, Double> simById = new HashMap<>();
        for (LuceneIndexService.LuceneHit hit : knn) {
            double cos = 2.0 * hit.score() - 1.0;
            simById.merge(hit.chunkId(), cos, Math::max);
        }
        int pool = Math.max(limit * 3, eachTop);
        Map<Long, Integer> perDoc = new HashMap<>();
        List<SearchHit> hits = new ArrayList<>();
        List<SearchHit> rest = new ArrayList<>();
        for (RrfFusion.Fused fused : RrfFusion.fuse(rankings, rrfK, pool)) {
            LuceneIndexService.LuceneHit raw = byId.get(Long.parseLong(fused.id()));
            if (raw == null) {
                continue;
            }
            SearchHit hit = toHit(raw, fused.score());
            hit.setSimilarity(simById.get(raw.chunkId()));
            int count = perDoc.getOrDefault(raw.documentId(), 0);
            if (hits.size() < limit && count < MAX_HITS_PER_DOC) {
                perDoc.put(raw.documentId(), count + 1);
                hits.add(hit);
            } else {
                rest.add(hit);
            }
        }
        while (hits.size() < limit && !rest.isEmpty()) {
            hits.add(rest.remove(0));
        }
        if (rerank && hits.size() > 1) {
            long tRerank = System.currentTimeMillis();
            hits = applyRerank(query, hits, limit, rerankDegraded);
            if (timer != null) {
                timer.rerankMs += System.currentTimeMillis() - tRerank;
            }
        }
        fillTitles(hits);
        assignIndexes(hits);
        return hits;
    }

    /** Small-to-Big：命中块向两侧各扩一块，缓解跨块条款被截断导致的断章取义 */
    private void expandContext(List<SearchHit> hits) {
        for (SearchHit hit : hits) {
            hit.setContext(hit.getContent());
            if (hit.getChunkId() == null || hit.getDocumentId() == null) {
                continue;
            }
            try {
                KbChunk self = chunkMapper.selectById(hit.getChunkId());
                if (self == null || self.getChunkIndex() == null) {
                    continue;
                }
                int idx = self.getChunkIndex();
                List<KbChunk> around = chunkMapper.selectList(
                        new LambdaQueryWrapper<KbChunk>()
                                .eq(KbChunk::getDocumentId, hit.getDocumentId())
                                .between(KbChunk::getChunkIndex, idx - 1, idx + 1)
                                .orderByAsc(KbChunk::getChunkIndex));
                // 按 chunkIndex 自然顺序拼接（前一块 → 命中块 → 后一块）。原先把命中块提到最前，
                // 上下文变成「第六条、第五条、第七条」，引用卡正文读起来像乱序，高亮也落在中段。
                StringBuilder sb = new StringBuilder();
                for (KbChunk chunk : around) {
                    if (chunk.getContent() == null) {
                        continue;
                    }
                    if (sb.length() > 0) {
                        sb.append('\n');
                    }
                    sb.append(chunk.getContent());
                }
                String merged = sb.toString().trim();
                hit.setContext(merged.length() > 1800 ? merged.substring(0, 1800) : merged);
            } catch (Exception e) {
                log.warn("expand context failed, chunkId={}: {}", hit.getChunkId(), e.getMessage());
            }
        }
    }

    /**
     * 追加一路查询（HyDE 假设条文）并合并结果。
     * 只跑新增这一路，不重跑原有查询；合并时按 chunkId 去重，分数高者胜。
     * 若新增片段用原问题重排后仍全部低于死线，再用"原问题 + 假设条文"对它们单独重排一次。
     */
    public RetrievalResult extendWithQuery(Long kbId, String rerankQuery, String extraQuery,
                                           List<SearchHit> existing) {
        ModelConfig config = modelConfigService.current();
        int each = clamp(config.getRetrieveTopK(), 5, 50, 20);
        int fusionKeep = clamp(config.getRerankTopN(), 1, 20, 10);
        int promptN = clamp(config.getPromptTopN(), 1, 10, 5);
        boolean rerank = config.getEnableRerank() != null && config.getEnableRerank() == 1;
        int rrfK = clamp(config.getRrfK(), 1, 200, 60);

        StageTimer timer = new StageTimer();
        // 假设条文是召回通道，网撒大一些，精度交给后面的重排
        QueryResult extra = searchOne(kbId, extraQuery, Math.min(50, each * 2));
        timer.embedMs = extra.embedMs();
        timer.bm25Ms = extra.bm25Ms();
        timer.knnMs = extra.knnMs();

        List<SearchHit> added = new ArrayList<>();
        for (RrfFusion.Fused fused : RrfFusion.fuse(extra.rankings(), rrfK, fusionKeep)) {
            LuceneIndexService.LuceneHit raw = extra.hits().get(Long.parseLong(fused.id()));
            if (raw != null) {
                added.add(toHit(raw, fused.score()));
            }
        }
        if (added.isEmpty()) {
            return new RetrievalResult(existing, false, false, timer);
        }

        boolean[] rerankDegraded = new boolean[1];
        Map<Long, SearchHit> byId = new java.util.LinkedHashMap<>();
        for (SearchHit hit : existing) {
            byId.put(hit.getChunkId(), hit);
        }
        for (SearchHit hit : added) {
            SearchHit old = byId.get(hit.getChunkId());
            if (old == null || score(hit) > score(old)) {
                byId.put(hit.getChunkId(), hit);
            }
        }
        List<SearchHit> hits = new ArrayList<>(byId.values());
        hits.sort((a, b) -> Double.compare(score(b), score(a)));

        if (rerank && hits.size() > 1) {
            long tRerank = System.currentTimeMillis();
            // 这批候选是用假设条文召回的，重排时把假设条文一起给模型，才能把"交往"这类同义片段顶上来
            hits = applyRerank(rerankQuery + "\n" + extraQuery, hits, fusionKeep, rerankDegraded);
            timer.rerankMs += System.currentTimeMillis() - tRerank;
        }

        hits = dedupeAndFilter(hits);
        // HyDE 召回的片段天然排在后面，多带 3 条进 Prompt，否则等于白召回
        int keep = promptN + 3;
        if (hits.size() > keep) {
            hits = new ArrayList<>(hits.subList(0, keep));
        }
        fillTitles(hits);
        expandContext(hits);
        assignIndexes(hits);
        log.info("hyde extend: added={} merged={} top={} ids={}", added.size(), hits.size(),
                hits.stream().limit(3)
                        .map(h -> h.getChunkId() + ":" + String.format("%.3f", score(h)))
                        .toList(),
                added.stream().limit(25).map(SearchHit::getChunkId).toList());
        return new RetrievalResult(hits, rerankDegraded[0], rerank && !rerankDegraded[0], timer);
    }

    private double score(SearchHit hit) {
        return hit.getScore() == null ? 0 : hit.getScore();
    }

    private List<SearchHit> cutLowScores(List<SearchHit> hits) {
        if (hits.size() <= 1) {
            return hits;
        }
        double top = score(hits.get(0));
        if (top <= 0) {
            return hits;
        }
        double floor = top < 0.55 ? top * 0.5 : Math.max(0.12, top * 0.3);
        List<SearchHit> kept = new ArrayList<>();
        for (SearchHit hit : hits) {
            if (score(hit) >= floor) {
                kept.add(hit);
            }
        }
        if (kept.isEmpty()) {
            kept.add(hits.get(0));
        }
        return kept;
    }

    private List<SearchHit> applyRerank(String query, List<SearchHit> hits, int limit, boolean[] rerankDegraded) {
        List<String> docs = hits.stream().map(SearchHit::getContent).toList();
        List<RerankClient.ScoredIndex> ranked = rerankClient.rerank(query, docs, limit);
        if (ranked == null || ranked.isEmpty()) {
            // 空结果同样视为降级：否则分数仍是 RRF 量级，会被 CRAG 阈值误判成"库里没有"
            if (rerankDegraded != null) {
                rerankDegraded[0] = true;
            }
            return hits;
        }
        List<SearchHit> reordered = new ArrayList<>();
        for (RerankClient.ScoredIndex item : ranked) {
            if (item.index() < 0 || item.index() >= hits.size()) {
                continue;
            }
            SearchHit hit = hits.get(item.index());
            hit.setScore(item.score());
            reordered.add(hit);
        }
        return reordered.isEmpty() ? hits : reordered;
    }

    private void fillTitles(List<SearchHit> hits) {
        Map<Long, String> titles = new HashMap<>();
        Set<Long> orphanIds = new java.util.HashSet<>();
        for (SearchHit hit : hits) {
            if (hit.getDocumentId() == null) {
                orphanIds.add(-1L);
                continue;
            }
            if (titles.containsKey(hit.getDocumentId())) {
                hit.setDocumentTitle(titles.get(hit.getDocumentId()));
                continue;
            }
            KbDocument document = documentMapper.selectById(hit.getDocumentId());
            if (document == null) {
                // 索引孤儿：文档已删除但分块仍在 Lucene（历史竞态残留），直接丢弃
                orphanIds.add(hit.getDocumentId());
                titles.put(hit.getDocumentId(), null);
                continue;
            }
            titles.put(hit.getDocumentId(), document.getTitle());
            hit.setDocumentTitle(document.getTitle());
        }
        if (!orphanIds.isEmpty()) {
            hits.removeIf(hit -> hit.getDocumentId() != null && orphanIds.contains(hit.getDocumentId()));
            log.warn("dropped {} orphan index hits (deleted documents)", orphanIds.size());
        }
    }

    private static int clamp(Integer value, int min, int max, int fallback) {
        if (value == null) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    private SearchHit toHit(LuceneIndexService.LuceneHit raw, double score) {
        SearchHit hit = new SearchHit();
        hit.setChunkId(raw.chunkId());
        hit.setKbId(raw.kbId());
        hit.setDocumentId(raw.documentId());
        hit.setContent(raw.content());
        hit.setHeading(raw.heading());
        hit.setPageNo(raw.pageNo());
        hit.setScore(score);
        return hit;
    }
}
