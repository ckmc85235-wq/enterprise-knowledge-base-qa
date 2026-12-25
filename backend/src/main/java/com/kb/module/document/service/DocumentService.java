package com.kb.module.document.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kb.common.api.ErrorCode;
import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.exception.BusinessException;
import com.kb.module.admin.service.AuditService;
import com.kb.module.document.dto.DocumentDtos;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.document.storage.FileStorageService;
import com.kb.module.ingestion.entity.ParseLog;
import com.kb.module.ingestion.mapper.ParseLogMapper;
import com.kb.module.ingestion.entity.KbChunk;
import com.kb.module.ingestion.mapper.KbChunkMapper;
import com.kb.module.ingestion.service.ChunkStoreService;
import com.kb.module.ingestion.service.IngestionService;
import com.kb.module.kb.service.KbAccessService;
import com.kb.module.rag.lucene.LuceneIndexService;
import com.kb.security.KbPermissionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentService {

    private final KbDocumentMapper documentMapper;
    private final KbChunkMapper chunkMapper;
    private final KbAccessService kbAccessService;
    private final KbPermissionService permissionService;
    private final FileStorageService fileStorageService;
    private final IngestionService ingestionService;
    private final ChunkStoreService chunkStoreService;
    private final LuceneIndexService luceneIndexService;
    private final AuditService auditService;
    private final ParseLogMapper parseLogMapper;
    private final com.kb.module.rag.KbCacheEvictor cacheEvictor;
    private final OcrService ocrService;

    private static final long OCR_MAX_SIZE = 100 * 1024 * 1024L;
    private static final int OCR_MAX_PAGES = 500;

    public DocumentDtos.DocumentVO ocrUpload(Long kbId, MultipartFile file) {
        kbAccessService.requireEditKb(kbId);
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "empty file");
        }
        if (file.getSize() > OCR_MAX_SIZE) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE, "扫描件最大 100MB");
        }
        String name = file.getOriginalFilename();
        if (name == null || !name.toLowerCase().endsWith(".pdf")) {
            throw new BusinessException(ErrorCode.FILE_TYPE_NOT_ALLOWED, "OCR 仅支持 PDF 扫描件");
        }
        java.nio.file.Path tmp = null;
        int pages;
        try {
            tmp = java.nio.file.Files.createTempFile("ocr-upload-", ".pdf");
            file.transferTo(tmp.toFile());
            try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(tmp.toFile())) {
                pages = doc.getNumberOfPages();
                if (pages > OCR_MAX_PAGES) {
                    throw new BusinessException(ErrorCode.FILE_TOO_LARGE,
                            "扫描件 " + pages + " 页，超过上限 " + OCR_MAX_PAGES + " 页");
                }
                org.apache.pdfbox.text.PDFTextStripper stripper = new org.apache.pdfbox.text.PDFTextStripper();
                stripper.setStartPage(1);
                stripper.setEndPage(Math.min(3, pages));
                String sample = stripper.getText(doc);
                if (sample != null && sample.strip().length() > 50) {
                    throw new BusinessException(ErrorCode.BAD_REQUEST, "该 PDF 含文本层，请使用普通上传");
                }
            } catch (BusinessException e) {
                throw e;
            } catch (Exception e) {
                log.error("pdf parse failed during ocr upload, file={}", name, e);
                throw new BusinessException(ErrorCode.BAD_REQUEST, "PDF 文件解析失败，请检查文件是否损坏或加密");
            }
            byte[] bytes = java.nio.file.Files.readAllBytes(tmp);
            FileStorageService.FileUploadResult stored = fileStorageService.upload(name, bytes, kbId, OCR_MAX_SIZE);
            KbDocument document = new KbDocument();
            document.setKbId(kbId);
            document.setTitle(titleOf(name));
            document.setFileName(name);
            document.setObjectName(stored.objectName());
            document.setFileSize(stored.size());
            document.setFileType("pdf");
            document.setUploaderId(permissionService.currentUserIdOrThrow());
            document.setParseStatus("PARSING");
            document.setChunkCount(0);
            documentMapper.insert(document);
            auditService.log("DOC_OCR_UPLOAD", String.valueOf(document.getId()), name + " pages=" + pages);
            if (!submitOrMarkFailed(document.getId(), () -> ocrService.ocrAsync(document.getId(), pages))) {
                throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "解析队列已满，请稍后重试");
            }
            return toVO(document);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.FILE_UPLOAD_FAILED, "上传失败: " + e.getMessage());
        } finally {
            if (tmp != null) {
                try {
                    java.nio.file.Files.deleteIfExists(tmp);
                } catch (Exception ignored) {
                }
            }
        }
    }

    public PageResult<DocumentDtos.DocumentVO> page(Long kbId, PageQuery query) {
        kbAccessService.requireRead(kbId);
        LambdaQueryWrapper<KbDocument> wrapper = new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .orderByDesc(KbDocument::getId);
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            wrapper.like(KbDocument::getTitle, query.getKeyword().trim());
        }
        Page<KbDocument> page = documentMapper.selectPage(new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        List<Long> docIds = page.getRecords().stream().map(KbDocument::getId).toList();
        java.util.Map<Long, Long> lastCost = new java.util.HashMap<>();
        if (!docIds.isEmpty()) {
            List<ParseLog> logs = parseLogMapper.selectList(new LambdaQueryWrapper<ParseLog>()
                    .in(ParseLog::getDocumentId, docIds)
                    .orderByDesc(ParseLog::getId));
            for (ParseLog logEntry : logs) {
                lastCost.putIfAbsent(logEntry.getDocumentId(), logEntry.getTotalMs());
            }
        }
        // 入库体检：一次分组查询算出每份文档的块均长与短块占比，异常的在列表标黄
        java.util.Map<Long, Object[]> health = new java.util.HashMap<>();
        if (!docIds.isEmpty()) {
            List<java.util.Map<String, Object>> rows = chunkMapper.selectMaps(
                    new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<com.kb.module.ingestion.entity.KbChunk>()
                            .select("document_id AS docId", "COUNT(*) AS cnt",
                                    "ROUND(AVG(char_count)) AS avgLen",
                                    "ROUND(SUM(CASE WHEN char_count < 50 THEN 1 ELSE 0 END) / COUNT(*), 3) AS smallRatio")
                            .in("document_id", docIds)
                            .groupBy("document_id"));
            for (java.util.Map<String, Object> row : rows) {
                Object docId = column(row, "docid");
                if (docId instanceof Number) {
                    health.put(((Number) docId).longValue(),
                            new Object[]{column(row, "cnt"), column(row, "avglen"), column(row, "smallratio")});
                }
            }
        }
        List<DocumentDtos.DocumentVO> list = new ArrayList<>();
        for (KbDocument document : page.getRecords()) {
            DocumentDtos.DocumentVO vo = toVO(document);
            vo.setLastCostMs(lastCost.get(document.getId()));
            Object[] h = health.get(document.getId());
            if (h != null) {
                vo.setChunkCount(h[0] == null ? null : ((Number) h[0]).intValue());
                vo.setAvgChunkLen(h[1] == null ? null : ((Number) h[1]).intValue());
                vo.setSmallChunkRatio(h[2] == null ? null : ((Number) h[2]).doubleValue());
            }
            list.add(vo);
        }
        return PageResult.of(page.getTotal(), list);
    }

    public DocumentDtos.DocumentVO upload(Long kbId, MultipartFile file) {
        kbAccessService.requireEditKb(kbId);
        String hash;
        try {
            hash = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(file.getBytes()));
        } catch (Exception e) {
            log.error("hash failed", e);
            throw new BusinessException(ErrorCode.FILE_UPLOAD_FAILED, "文件读取失败，无法计算指纹");
        }
        KbDocument duplicate = documentMapper.selectOne(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .eq(KbDocument::getContentHash, hash)
                .ne(KbDocument::getParseStatus, "FAILED")
                .ne(KbDocument::getParseStatus, "TRUNCATED")
                .last("LIMIT 1"));
        if (duplicate != null) {
            throw new BusinessException(ErrorCode.FILE_DUPLICATED, "该知识库已存在相同内容的文档：" + duplicate.getTitle());
        }
        FileStorageService.FileUploadResult stored = fileStorageService.upload(file, kbId);
        KbDocument document = new KbDocument();
        document.setKbId(kbId);
        document.setTitle(titleOf(stored.fileName()));
        document.setFileName(stored.fileName());
        document.setObjectName(stored.objectName());
        document.setFileSize(stored.size());
        document.setFileType(stored.extension());
        document.setContentHash(hash);
        document.setUploaderId(permissionService.currentUserIdOrThrow());
        document.setParseStatus("UPLOADED");
        document.setChunkCount(0);
        document.setDeleted(0);
        try {
            documentMapper.insert(document);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发上传同一文件：查重窗口被绕过，由唯一索引兜底
            log.warn("duplicate document rejected by unique index: kbId={}, hash={}", kbId, hash);
            try {
                fileStorageService.delete(stored.objectName());
            } catch (Exception ignored) {
            }
            throw new BusinessException(ErrorCode.FILE_DUPLICATED, "该文件已在知识库中（或正在解析中）");
        }
        auditService.log("DOC_UPLOAD", String.valueOf(document.getId()), stored.fileName());
        submitOrMarkFailed(document.getId(), () -> ingestionService.ingestAsync(document.getId()));
        return toVO(document);
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void delete(Long kbId, Long documentId) {
        kbAccessService.requireEditKb(kbId);
        KbDocument document = mustGet(kbId, documentId);
        // 索引先删且不允许失败：索引里存了正文（Field.Store.YES），残留等于已删文档仍可被检索
        try {
            luceneIndexService.deleteDocument(documentId);
        } catch (Exception e) {
            log.error("delete lucene index failed, documentId={}", documentId, e);
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "删除索引失败，请稍后重试");
        }
        // 软删前清空指纹：否则"上传→删除→再上传→再删除"会撞唯一索引 uk_kb_hash
        documentMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbDocument>()
                .eq(KbDocument::getId, documentId)
                .set(KbDocument::getContentHash, null));
        documentMapper.deleteById(documentId);
        chunkStoreService.deleteByDocument(documentId);
        parseLogMapper.delete(new LambdaQueryWrapper<ParseLog>()
                .eq(ParseLog::getDocumentId, documentId));
        if (document.getObjectName() != null) {
            String objectName = document.getObjectName();
            cleanup(documentId, "minio", () -> fileStorageService.delete(objectName));
        }
        cacheEvictor.evict(kbId);
        auditService.log("DOC_DELETE", String.valueOf(documentId), document.getTitle());
    }

    /** 队列满时把文档标 FAILED，避免永远停在 UPLOADED/PARSING；返回是否提交成功 */
    private boolean submitOrMarkFailed(Long documentId, Runnable submit) {
        try {
            submit.run();
            return true;
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.error("ingestion queue full, documentId={}", documentId, e);
            KbDocument doc = documentMapper.selectById(documentId);
            if (doc != null) {
                doc.setParseStatus("FAILED");
                doc.setParseError("解析队列已满，请稍后重试");
                documentMapper.updateById(doc);
            }
            return false;
        }
    }

    private void cleanup(Long documentId, String kind, Cleanup action) {
        Exception last = null;
        for (int i = 0; i < 3; i++) {
            try {
                action.run();
                return;
            } catch (Exception e) {
                last = e;
                try {
                    Thread.sleep(200L * (i + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        log.error("cleanup {} failed, documentId={}", kind, documentId, last);
        auditService.log("DOC_CLEANUP_FAIL", String.valueOf(documentId), kind + ":" + (last == null || last.getMessage() == null ? last : last.getMessage()));
    }

    @FunctionalInterface
    private interface Cleanup {
        void run() throws Exception;
    }

    public void reparse(Long kbId, Long documentId) {
        kbAccessService.requireEditKb(kbId);
        KbDocument document = mustGet(kbId, documentId);
        boolean ocrResume = "pdf".equalsIgnoreCase(document.getFileType())
                && document.getParseError() != null && document.getParseError().startsWith("OCR 失败");
        document.setParseStatus("PARSING");
        document.setParseError(null);
        documentMapper.updateById(document);
        boolean submitted = ocrResume
                ? submitOrMarkFailed(documentId, () -> ocrService.ocrAsync(documentId, 0))
                : submitOrMarkFailed(documentId, () -> ingestionService.ingestAsync(documentId));
        if (!submitted) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE, "解析队列已满，请稍后重试");
        }
    }

    public List<DocumentDtos.ChunkVO> chunks(Long kbId, Long documentId, Integer limit) {
        kbAccessService.requireRead(kbId);
        mustGet(kbId, documentId);
        int capped = limit == null ? 500 : Math.max(1, Math.min(limit, 2000));
        List<KbChunk> chunks = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getDocumentId, documentId)
                .orderByAsc(KbChunk::getChunkIndex)
                .last("LIMIT " + capped));
        List<DocumentDtos.ChunkVO> list = new ArrayList<>();
        for (KbChunk chunk : chunks) {
            DocumentDtos.ChunkVO vo = new DocumentDtos.ChunkVO();
            vo.setId(chunk.getId());
            vo.setChunkIndex(chunk.getChunkIndex());
            vo.setHeading(chunk.getHeading());
            vo.setPageNo(chunk.getPageNo());
            vo.setCharCount(chunk.getCharCount());
            vo.setContent(chunk.getContent());
            list.add(vo);
        }
        return list;
    }

    public List<DocumentDtos.ParseLogVO> parseLogs(Long kbId, Long documentId) {
        kbAccessService.requireRead(kbId);
        mustGet(kbId, documentId);
        List<ParseLog> logs = parseLogMapper.selectList(new LambdaQueryWrapper<ParseLog>()
                .eq(ParseLog::getDocumentId, documentId)
                .orderByDesc(ParseLog::getId)
                .last("LIMIT 10"));
        List<DocumentDtos.ParseLogVO> list = new ArrayList<>();
        for (ParseLog logEntry : logs) {
            DocumentDtos.ParseLogVO vo = new DocumentDtos.ParseLogVO();
            vo.setId(logEntry.getId());
            vo.setDocumentId(logEntry.getDocumentId());
            vo.setStatus(logEntry.getStatus());
            vo.setDownloadMs(logEntry.getDownloadMs());
            vo.setParseMs(logEntry.getParseMs());
            vo.setChunkMs(logEntry.getChunkMs());
            vo.setEmbedMs(logEntry.getEmbedMs());
            vo.setStoreDbMs(logEntry.getStoreDbMs());
            vo.setStoreIndexMs(logEntry.getStoreIndexMs());
            vo.setTotalMs(logEntry.getTotalMs());
            vo.setChunkCount(logEntry.getChunkCount());
            vo.setErrorMessage(logEntry.getErrorMessage());
            vo.setCreateTime(logEntry.getCreateTime());
            list.add(vo);
        }
        return list;
    }

    public ResponseEntity<byte[]> download(Long kbId, Long documentId) {
        kbAccessService.requireRead(kbId);
        KbDocument document = mustGet(kbId, documentId);
        byte[] bytes = fileStorageService.download(document.getObjectName());
        String encoded = URLEncoder.encode(document.getFileName() == null ? "file" : document.getFileName(), StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(bytes);
    }

    private KbDocument mustGet(Long kbId, Long documentId) {
        KbDocument document = documentMapper.selectById(documentId);
        if (document == null || !kbId.equals(document.getKbId())) {
            throw new BusinessException(ErrorCode.DOC_NOT_FOUND);
        }
        return document;
    }

    /** 结果集列名大小写与顺序不固定，按名字取 */
    private static Object column(java.util.Map<String, Object> row, String name) {
        for (java.util.Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey().replace("_", "").equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private DocumentDtos.DocumentVO toVO(KbDocument document) {
        DocumentDtos.DocumentVO vo = new DocumentDtos.DocumentVO();
        vo.setId(document.getId());
        vo.setKbId(document.getKbId());
        vo.setTitle(document.getTitle());
        vo.setFileName(document.getFileName());
        vo.setFileType(document.getFileType());
        vo.setFileSize(document.getFileSize());
        vo.setParseStatus(document.getParseStatus());
        vo.setParseError(document.getParseError());
        vo.setChunkCount(document.getChunkCount());
        vo.setCreateTime(document.getCreateTime());
        return vo;
    }

    private String titleOf(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "未命名文档";
        }
        int idx = fileName.lastIndexOf('.');
        String base = idx > 0 ? fileName.substring(0, idx) : fileName;
        return base.isBlank() ? fileName : base;
    }
}
