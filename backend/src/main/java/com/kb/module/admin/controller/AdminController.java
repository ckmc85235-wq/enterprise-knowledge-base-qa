package com.kb.module.admin.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.api.Result;
import com.kb.module.admin.entity.AuditLog;
import com.kb.module.admin.dto.JudgeDtos;
import com.kb.module.admin.entity.ModelConfig;
import com.kb.module.admin.service.AdminService;
import com.kb.module.admin.service.ExportService;
import com.kb.module.admin.service.ModelConfigService;
import com.kb.module.chat.dto.ChatDtos;
import com.kb.module.chat.mapper.ChatSessionMapper;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.kb.entity.KbMember;
import com.kb.module.kb.mapper.KbMemberMapper;
import com.kb.module.kb.mapper.KnowledgeBaseMapper;
import com.kb.security.KbPermissionService;
import com.kb.security.SecurityContext;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Tag(name = "管理后台")
@RestController
@RequiredArgsConstructor
public class AdminController {

    private final AdminService adminService;
    private final ExportService exportService;
    private final com.kb.module.admin.service.JudgeService judgeService;
    private final ModelConfigService modelConfigService;
    private final KbPermissionService permissionService;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbMemberMapper kbMemberMapper;
    private final KbDocumentMapper documentMapper;
    private final ChatSessionMapper sessionMapper;

    @Operation(summary = "工作台统计")
    @GetMapping("/api/dashboard/summary")
    public Result<Map<String, Object>> summary() {
        Long userId = permissionService.currentUserIdOrThrow();
        long kbCount;
        long docCount;
        if (permissionService.isAdmin()) {
            kbCount = knowledgeBaseMapper.selectCount(null);
            docCount = documentMapper.selectCount(null);
        } else {
            List<Long> ids = new java.util.ArrayList<>();
            knowledgeBaseMapper.selectList(new LambdaQueryWrapper<com.kb.module.kb.entity.KnowledgeBase>()
                    .eq(com.kb.module.kb.entity.KnowledgeBase::getOwnerId, userId))
                    .forEach(kb -> ids.add(kb.getId()));
            kbMemberMapper.selectList(new LambdaQueryWrapper<KbMember>().eq(KbMember::getUserId, userId))
                    .forEach(m -> ids.add(m.getKbId()));
            kbCount = ids.stream().distinct().count();
            docCount = ids.isEmpty() ? 0 : documentMapper.selectCount(
                    new LambdaQueryWrapper<com.kb.module.document.entity.KbDocument>()
                            .in(com.kb.module.document.entity.KbDocument::getKbId, ids));
        }
        long chatCount = sessionMapper.selectCount(new LambdaQueryWrapper<com.kb.module.chat.entity.ChatSession>()
                .eq(com.kb.module.chat.entity.ChatSession::getUserId, userId));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kbCount", kbCount);
        data.put("docCount", docCount);
        data.put("chatCount", chatCount);
        data.put("username", SecurityContext.getUsername());
        return Result.success(data);
    }

    @Operation(summary = "后台统计")
    @GetMapping("/api/admin/stats")
    public Result<Map<String, Object>> stats() {
        permissionService.requireAdmin();
        return Result.success(adminService.stats());
    }

    @Operation(summary = "判官评测-启动")
    @PostMapping("/api/admin/judge/run")
    public Result<JudgeDtos.RunResponse> judgeRun(@RequestParam Long kbId,
                                                  @RequestParam(required = false) Integer limit) {
        permissionService.requireAdmin();
        return Result.success(judgeService.run(kbId, limit));
    }

    @Operation(summary = "判官评测-进度与汇总")
    @GetMapping("/api/admin/judge/{taskId}")
    public Result<JudgeDtos.TaskStatus> judgeStatus(@PathVariable String taskId) {
        permissionService.requireAdmin();
        return Result.success(judgeService.status(taskId));
    }

    @Operation(summary = "判官评测-固定种子抽样（人工抽检）")
    @GetMapping("/api/admin/judge/{taskId}/sample")
    public Result<List<JudgeDtos.Row>> judgeSample(@PathVariable String taskId,
                                                   @RequestParam(defaultValue = "42") long seed,
                                                   @RequestParam(defaultValue = "20") int n) {
        permissionService.requireAdmin();
        return Result.success(judgeService.sample(taskId, seed, n));
    }

    @Operation(summary = "判官评测-对抗样本区分度验证")
    @PostMapping("/api/admin/judge/adversarial")
    public Result<List<JudgeDtos.Row>> judgeAdversarial(@RequestParam Long kbId,
                                                        @RequestParam(defaultValue = "5") int n,
                                                        @RequestParam(defaultValue = "42") long seed) {
        permissionService.requireAdmin();
        return Result.success(judgeService.adversarial(kbId, n, seed));
    }

    @Operation(summary = "导出对话记录 CSV（带 BOM）")
    @GetMapping("/api/admin/export/conversations")
    public void exportConversations(
            @RequestParam(required = false) Long kbId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            HttpServletResponse response) throws IOException {
        permissionService.requireAdmin();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        LocalDateTime f = from == null || from.isBlank() ? null : LocalDateTime.parse(from, fmt);
        LocalDateTime t = to == null || to.isBlank() ? null : LocalDateTime.parse(to, fmt);
        response.setContentType("text/csv;charset=UTF-8");
        String encoded = exportService.encodedFilename("conversations", "csv");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        exportService.exportConversations(kbId, f, t, response.getOutputStream());
    }

    @Operation(summary = "导出审计日志 CSV（带 BOM）")
    @GetMapping("/api/admin/export/audit-logs")
    public void exportAuditLogs(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String action,
            HttpServletResponse response) throws IOException {
        permissionService.requireAdmin();
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        LocalDateTime f = from == null || from.isBlank() ? null : LocalDateTime.parse(from, fmt);
        LocalDateTime t = to == null || to.isBlank() ? null : LocalDateTime.parse(to, fmt);
        response.setContentType("text/csv;charset=UTF-8");
        String encoded = exportService.encodedFilename("audit-logs", "csv");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        exportService.exportAuditLogs(f, t, action, response.getOutputStream());
    }

    @Operation(summary = "质量趋势（近 N 天，默认 7，上限 30）")
    @GetMapping("/api/admin/quality-trend")
    public Result<Map<String, Object>> qualityTrend(@RequestParam(defaultValue = "7") int days) {
        permissionService.requireAdmin();
        return Result.success(adminService.qualityTrend(days));
    }

    @GetMapping("/api/admin/citation-stats")
    public Result<Map<String, Object>> citationStats() {
        permissionService.requireAdmin();
        return Result.success(adminService.citationStats());
    }

    @Operation(summary = "运行态指标")
    @GetMapping("/api/admin/metrics")
    public Result<Map<String, Object>> metrics() {
        permissionService.requireAdmin();
        return Result.success(com.kb.common.util.Metrics.snapshot());
    }

    @Operation(summary = "操作日志")
    @GetMapping("/api/admin/logs")
    public Result<PageResult<AuditLog>> logs(PageQuery query) {
        permissionService.requireAdmin();
        return Result.success(adminService.logs(query));
    }

    @Operation(summary = "模型配置")
    @GetMapping("/api/admin/model-config")
    public Result<ModelConfig> config() {
        permissionService.requireAdmin();
        return Result.success(modelConfigService.view());
    }

    @Operation(summary = "更新模型配置")
    @PutMapping("/api/admin/model-config")
    public Result<ModelConfig> updateConfig(@RequestBody ModelConfig config) {
        permissionService.requireAdmin();
        return Result.success(modelConfigService.update(config));
    }

    @Operation(summary = "重建 Lucene 索引")
    @PostMapping("/api/admin/reindex")
    public Result<Map<String, Object>> reindex() {
        permissionService.requireAdmin();
        return Result.success(Map.of("chunks", adminService.reindex()));
    }

    @Operation(summary = "反馈列表")
    @GetMapping("/api/admin/feedback")
    public Result<List<ChatDtos.FeedbackItem>> feedback(
            @RequestParam(required = false) String feedback,
            @RequestParam(required = false) String reason) {
        permissionService.requireAdmin();
        return Result.success(adminService.feedback(feedback, reason));
    }

    @Operation(summary = "批量写入知识库")
    @PostMapping("/api/admin/feedback/batch-to-kb")
    public Result<Map<String, Object>> feedbackBatchToKb(@RequestBody Map<String, Object> body) {
        permissionService.requireAdmin();
        Object idsObj = body.get("messageIds");
        Object kbObj = body.get("kbId");
        if (!(idsObj instanceof List<?>) || kbObj == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "messageIds 与 kbId 必填");
        }
        try {
            List<Long> messageIds = ((List<?>) idsObj).stream()
                    .map(v -> Long.valueOf(String.valueOf(v)))
                    .toList();
            Long kbId = Long.valueOf(String.valueOf(kbObj));
            return Result.success(adminService.feedbackBatchToKb(messageIds, kbId));
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "messageIds/kbId 格式错误");
        }
    }

    @Operation(summary = "点踩原因分布")
    @GetMapping("/api/admin/feedback/reasons")
    public Result<List<Map<String, Object>>> feedbackReasons() {
        permissionService.requireAdmin();
        return Result.success(adminService.feedbackReasons());
    }

    @Operation(summary = "点踩回答写入知识库")
    @PostMapping("/api/admin/feedback/{messageId}/to-kb")
    public Result<Map<String, Object>> feedbackToKb(@PathVariable Long messageId, @RequestBody ChatDtos.FeedbackToKbRequest req) {
        permissionService.requireAdmin();
        return Result.success(adminService.feedbackToKb(messageId, req.getKbId()));
    }

    @Operation(summary = "对比实验")
    @PostMapping("/api/admin/experiments")
    public Result<Map<String, Object>> experiments(@RequestParam Long kbId) {
        permissionService.requireAdmin();
        return Result.success(adminService.experiment(kbId));
    }
    @Operation(summary = "实验历史列表")
    @GetMapping("/api/admin/experiment/history")
    public Result<List<Map<String, Object>>> experimentHistory() {
        permissionService.requireAdmin();
        return Result.success(adminService.experimentHistory());
    }

    @Operation(summary = "删除实验日志")
    @DeleteMapping("/api/admin/experiment")
    public Result<Void> experimentDelete(@RequestParam String name) {
        permissionService.requireAdmin();
        adminService.experimentDelete(name);
        return Result.success();
    }

    @Operation(summary = "实验日志内容（对比用）")
    @GetMapping("/api/admin/experiment/content")
    public Result<String> experimentContent(@RequestParam String name) {
        permissionService.requireAdmin();
        return Result.success(adminService.experimentContent(name));
    }

    @Operation(summary = "实验日志下载")
    @GetMapping("/api/admin/experiment/download")
    public org.springframework.http.ResponseEntity<byte[]> experimentDownload(@RequestParam String name) {
        permissionService.requireAdmin();
        byte[] data = adminService.experimentDownload(name);
        String encoded = java.net.URLEncoder.encode(name, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename*=UTF-8''" + encoded)
                .contentType(org.springframework.http.MediaType.APPLICATION_OCTET_STREAM)
                .body(data);
    }
}
