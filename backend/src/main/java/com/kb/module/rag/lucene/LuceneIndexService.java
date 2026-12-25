package com.kb.module.rag.lucene;

import com.kb.config.LuceneProperties;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.lucene.analysis.cjk.CJKAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.IntPoint;
import org.apache.lucene.document.KnnFloatVectorField;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.index.Term;
import org.apache.lucene.index.VectorSimilarityFunction;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.KnnFloatVectorQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.SearcherFactory;
import org.apache.lucene.search.SearcherManager;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
public class LuceneIndexService {

    private final LuceneProperties properties;
    private final Object writeLock = new Object();
    private Directory directory;
    private IndexWriter writer;
    private SearcherManager searcherManager;
    private CJKAnalyzer analyzer;

    public LuceneIndexService(LuceneProperties properties) throws IOException {
        this.properties = properties;
        Path path = Path.of(properties.getIndexDir()).toAbsolutePath().normalize();
        Files.createDirectories(path);
        this.analyzer = new CJKAnalyzer();
        this.directory = FSDirectory.open(path);
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);
        config.setSimilarity(new BM25Similarity());
        this.writer = new IndexWriter(directory, config);
        this.searcherManager = new SearcherManager(writer, new SearcherFactory() {
            @Override
            public IndexSearcher newSearcher(IndexReader reader, IndexReader previous) {
                IndexSearcher searcher = new IndexSearcher(reader);
                searcher.setSimilarity(new BM25Similarity());
                return searcher;
            }
        });
        log.info("Lucene index opened: {}", path);
    }

    public void replaceDocument(long documentId, List<IndexDoc> docs) throws IOException {
        synchronized (writeLock) {
            writer.deleteDocuments(new Term("documentId", String.valueOf(documentId)));
            addBatch(docs);
            commitRefresh();
        }
    }

    public void deleteDocument(long documentId) throws IOException {
        synchronized (writeLock) {
            writer.deleteDocuments(new Term("documentId", String.valueOf(documentId)));
            commitRefresh();
        }
    }

    public void deleteKnowledgeBase(long kbId) throws IOException {
        synchronized (writeLock) {
            writer.deleteDocuments(new Term("kbId", String.valueOf(kbId)));
            commitRefresh();
        }
    }

    public void rebuild(List<IndexDoc> docs) throws IOException {
        synchronized (writeLock) {
            writer.deleteAll();
            addBatch(docs);
            commitRefresh();
            log.info("Lucene rebuilt, docs={}", docs == null ? 0 : docs.size());
        }
    }

    public List<LuceneHit> searchBm25(long kbId, String queryText, int topN) {
        if (queryText == null || queryText.isBlank() || topN <= 0) {
            return List.of();
        }
        IndexSearcher searcher = null;
        try {
            searcher = searcherManager.acquire();
            if (searcher.getIndexReader().numDocs() == 0) {
                return List.of();
            }
            QueryParser parser = new QueryParser("content", analyzer);
            parser.setDefaultOperator(QueryParser.Operator.OR);
            Query parsed;
            try {
                parsed = parser.parse(QueryParser.escape(queryText));
            } catch (ParseException e) {
                log.warn("BM25 parse failed: {}", e.getMessage());
                return List.of();
            }
            BooleanQuery query = new BooleanQuery.Builder()
                    .add(new TermQuery(new Term("kbId", String.valueOf(kbId))), BooleanClause.Occur.FILTER)
                    .add(parsed, BooleanClause.Occur.MUST)
                    .build();
            return toHits(searcher, searcher.search(query, topN));
        } catch (Exception e) {
            log.warn("BM25 search failed: {}", e.getMessage());
            return List.of();
        } finally {
            release(searcher);
        }
    }

    public List<LuceneHit> searchKnn(long kbId, float[] vector, int topN) {
        if (vector == null || vector.length == 0 || topN <= 0) {
            return List.of();
        }
        IndexSearcher searcher = null;
        try {
            float[] normalized = fit(vector);
            searcher = searcherManager.acquire();
            if (searcher.getIndexReader().numDocs() == 0) {
                return List.of();
            }
            Query filter = new TermQuery(new Term("kbId", String.valueOf(kbId)));
            Query knn = new KnnFloatVectorQuery("vector", normalized, topN, filter);
            return toHits(searcher, searcher.search(knn, topN));
        } catch (Exception e) {
            log.warn("KNN search skipped: {}", e.getMessage());
            return List.of();
        } finally {
            release(searcher);
        }
    }

    public int numDocs() {
        try {
            return writer.getDocStats().numDocs;
        } catch (Exception e) {
            return 0;
        }
    }

    private void addBatch(List<IndexDoc> docs) throws IOException {
        if (docs == null || docs.isEmpty()) {
            return;
        }
        List<Document> batch = new ArrayList<>(docs.size());
        for (IndexDoc doc : docs) {
            batch.add(toLucene(doc));
        }
        writer.addDocuments(batch);
    }

    private void commitRefresh() throws IOException {
        writer.commit();
        searcherManager.maybeRefreshBlocking();
    }

    private void release(IndexSearcher searcher) {
        if (searcher == null) {
            return;
        }
        try {
            searcherManager.release(searcher);
        } catch (IOException e) {
            log.warn("release searcher failed: {}", e.getMessage());
        }
    }

    private Document toLucene(IndexDoc src) {
        Document doc = new Document();
        doc.add(new StringField("chunkId", String.valueOf(src.chunkId()), Field.Store.YES));
        doc.add(new StringField("kbId", String.valueOf(src.kbId()), Field.Store.YES));
        doc.add(new StringField("documentId", String.valueOf(src.documentId()), Field.Store.YES));
        doc.add(new TextField("content", src.content() == null ? "" : src.content(), Field.Store.YES));
        if (src.heading() != null && !src.heading().isBlank()) {
            doc.add(new StoredField("heading", src.heading()));
        }
        if (src.pageNo() != null) {
            doc.add(new IntPoint("pageNo", src.pageNo()));
            doc.add(new StoredField("pageNo", src.pageNo()));
        }
        if (src.vector() != null) {
            doc.add(new KnnFloatVectorField("vector", fit(src.vector()), VectorSimilarityFunction.COSINE));
        }
        return doc;
    }

    private float[] fit(float[] vector) {
        int dim = properties.getEmbeddingDim();
        if (vector.length != dim) {
            log.warn("embedding dim mismatch: got {} expected {}", vector.length, dim);
            throw new IllegalArgumentException("embedding dim mismatch: " + vector.length + " != " + dim);
        }
        return vector;
    }

    private List<LuceneHit> toHits(IndexSearcher searcher, TopDocs top) throws IOException {
        List<LuceneHit> hits = new ArrayList<>();
        if (top == null || top.scoreDocs == null) {
            return hits;
        }
        for (ScoreDoc scoreDoc : top.scoreDocs) {
            try {
                Document stored = searcher.storedFields().document(scoreDoc.doc);
                String page = stored.get("pageNo");
                hits.add(new LuceneHit(
                        parseLong(stored.get("chunkId")),
                        parseLong(stored.get("kbId")),
                        parseLong(stored.get("documentId")),
                        stored.get("content"),
                        stored.get("heading"),
                        page == null ? null : Integer.parseInt(page),
                        scoreDoc.score
                ));
            } catch (Exception e) {
                // 单条脏数据只丢这一条，不能让整次检索返回空
                log.warn("skip malformed lucene hit doc={}: {}", scoreDoc.doc, e.getMessage());
            }
        }
        return hits;
    }

    private long parseLong(String value) {
        if (value == null || value.isBlank()) {
            return 0L;
        }
        return Long.parseLong(value);
    }

    @PreDestroy
    public void close() {
        try {
            if (searcherManager != null) {
                searcherManager.close();
            }
            if (writer != null) {
                writer.close();
            }
            if (directory != null) {
                directory.close();
            }
        } catch (IOException e) {
            log.warn("close lucene failed: {}", e.getMessage());
        }
    }

    public record IndexDoc(
            long chunkId,
            long kbId,
            long documentId,
            String content,
            String heading,
            Integer pageNo,
            float[] vector
    ) {}

    public record LuceneHit(
            long chunkId,
            long kbId,
            long documentId,
            String content,
            String heading,
            Integer pageNo,
            float score
    ) {}
}
