package com.kb.module.document.controller;

import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.api.Result;
import com.kb.module.document.dto.DocumentDtos;
import com.kb.module.document.service.DocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@Tag(name = "文档")
@RestController
@RequestMapping("/api/kb/{kbId}/documents")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentService documentService;
    private final com.kb.common.util.RateLimiter rateLimiter;

    @Operation(summary = "文档分页")
    @GetMapping
    public Result<PageResult<DocumentDtos.DocumentVO>> page(@PathVariable Long kbId, PageQuery query) {
        return Result.success(documentService.page(kbId, query));
    }

    @Operation(summary = "上传并触发解析")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DocumentDtos.DocumentVO> upload(@PathVariable Long kbId, @RequestParam("file") MultipartFile file) {
        rateLimiter.check("upload", com.kb.security.SecurityContext.getUserId(), 10, "上传过于频繁，请稍后再试");
        return Result.success(documentService.upload(kbId, file));
    }

    @Operation(summary = "扫描件 OCR 上传")
    @PostMapping(value = "/ocr", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<DocumentDtos.DocumentVO> ocrUpload(@PathVariable Long kbId, @RequestParam("file") MultipartFile file) {
        return Result.success(documentService.ocrUpload(kbId, file));
    }

    @Operation(summary = "删除文档")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long kbId, @PathVariable Long id) {
        documentService.delete(kbId, id);
        return Result.success();
    }

    @Operation(summary = "重新解析")
    @PostMapping("/{id}/reparse")
    public Result<Void> reparse(@PathVariable Long kbId, @PathVariable Long id) {
        documentService.reparse(kbId, id);
        return Result.success();
    }

    @Operation(summary = "分块预览")
    @GetMapping("/{id}/chunks")
    public Result<List<DocumentDtos.ChunkVO>> chunks(@PathVariable Long kbId, @PathVariable Long id,
            @RequestParam(defaultValue = "500") Integer limit) {
        rateLimiter.check("chunks", com.kb.security.SecurityContext.getUserId(), 60, "查看过于频繁");
        return Result.success(documentService.chunks(kbId, id, limit));
    }

    @Operation(summary = "解析日志")
    @GetMapping("/{id}/parse-logs")
    public Result<List<DocumentDtos.ParseLogVO>> parseLogs(@PathVariable Long kbId, @PathVariable Long id) {
        return Result.success(documentService.parseLogs(kbId, id));
    }

    @Operation(summary = "下载原文件")
    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable Long kbId, @PathVariable Long id) {
        return documentService.download(kbId, id);
    }
}
