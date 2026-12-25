package com.kb.module.kb.controller;

import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.api.Result;
import com.kb.module.kb.dto.KbDtos;
import com.kb.module.kb.service.KbService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.List;

@Tag(name = "知识库")
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KbController {

    private final KbService kbService;
    private final com.kb.module.admin.service.ExportService exportService;
    private final com.kb.module.kb.service.KbAccessService kbAccessService;
    private final com.kb.common.util.RateLimiter rateLimiter;

    @Operation(summary = "知识库分页")
    @GetMapping
    public Result<PageResult<KbDtos.KbVO>> page(PageQuery query) {
        return Result.success(kbService.page(query));
    }

    @Operation(summary = "知识库详情")
    @GetMapping("/{id}")
    public Result<KbDtos.KbVO> detail(@PathVariable Long id) {
        return Result.success(kbService.detail(id));
    }

    @Operation(summary = "导出知识库分块 JSON（不含原件）")
    @GetMapping("/{id}/export/chunks")
    public void exportChunks(@PathVariable Long id, HttpServletResponse response) throws IOException {
        kbAccessService.requireRead(id);
        // 单次导出可达数 MB，按用户限流防反复拉取耗尽带宽/IO
        rateLimiter.check("export", com.kb.security.SecurityContext.getUserId(), 10, "导出过于频繁，请稍后再试");
        response.setContentType("application/json;charset=UTF-8");
        String encoded = exportService.encodedFilename("kb-" + id + "-chunks", "json");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        exportService.exportChunks(id, response.getOutputStream());
    }

    @Operation(summary = "创建知识库")
    @PostMapping
    public Result<KbDtos.KbVO> create(@Valid @RequestBody KbDtos.SaveRequest req) {
        rateLimiter.check("kb-create", com.kb.security.SecurityContext.getUserId(), 10, "建库过于频繁");
        return Result.success(kbService.create(req));
    }

    @Operation(summary = "更新知识库")
    @PutMapping("/{id}")
    public Result<KbDtos.KbVO> update(@PathVariable Long id, @Valid @RequestBody KbDtos.SaveRequest req) {
        return Result.success(kbService.update(id, req));
    }

    @Operation(summary = "删除知识库")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        kbService.delete(id);
        return Result.success();
    }

    @Operation(summary = "知识库动态")
    @GetMapping("/{id}/activities")
    public Result<List<Map<String, Object>>> activities(@PathVariable Long id,
                                                        @RequestParam(defaultValue = "20") Integer limit) {
        return Result.success(kbService.activities(id, limit));
    }

    @Operation(summary = "成员列表")
    @GetMapping("/{id}/members")
    public Result<List<KbDtos.MemberVO>> members(@PathVariable Long id) {
        return Result.success(kbService.members(id));
    }

    @Operation(summary = "添加或更新成员")
    @PostMapping("/{id}/members")
    public Result<Void> addMember(@PathVariable Long id, @Valid @RequestBody KbDtos.MemberRequest req) {
        kbService.addMember(id, req);
        return Result.success();
    }

    @Operation(summary = "申请加入知识库")
    @PostMapping("/{id}/join")
    public Result<Void> applyJoin(@PathVariable Long id, @RequestBody(required = false) Map<String, String> body) {
        kbService.applyJoin(id, body == null ? null : body.get("reason"));
        return Result.success();
    }

    @Operation(summary = "我的加入申请")
    @GetMapping("/join/mine")
    public Result<List<Map<String, Object>>> myJoinRequests() {
        return Result.success(kbService.myJoinRequests());
    }

    @Operation(summary = "待审批加入申请")
    @GetMapping("/{id}/join-requests")
    public Result<List<Map<String, Object>>> joinRequests(@PathVariable Long id) {
        return Result.success(kbService.joinRequests(id));
    }

    @Operation(summary = "审批加入申请")
    @PostMapping("/join/{requestId}/review")
    public Result<Void> reviewJoin(@PathVariable Long requestId, @RequestBody Map<String, Boolean> body) {
        kbService.reviewJoin(requestId, Boolean.TRUE.equals(body.get("approve")));
        return Result.success();
    }

    @Operation(summary = "我管理的库的待审批加入申请（通知铃铛）")
    @GetMapping("/join-requests/pending")
    public Result<List<Map<String, Object>>> pendingJoinRequests() {
        return Result.success(kbService.pendingJoinRequests());
    }

    @Operation(summary = "移除成员")
    @DeleteMapping("/{id}/members/{userId}")
    public Result<Void> removeMember(@PathVariable Long id, @PathVariable Long userId) {
        kbService.removeMember(id, userId);
        return Result.success();
    }
}
