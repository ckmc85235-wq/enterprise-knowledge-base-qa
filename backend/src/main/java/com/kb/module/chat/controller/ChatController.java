package com.kb.module.chat.controller;

import com.kb.common.api.ErrorCode;
import com.kb.common.api.Result;
import com.kb.common.exception.BusinessException;
import com.kb.module.chat.dto.ChatDtos;
import com.kb.module.chat.service.ChatService;
import com.kb.module.kb.service.KbAccessService;
import com.kb.module.rag.dto.SearchHit;
import com.kb.module.rag.service.RetrievalService;
import com.kb.security.KbPermissionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

@Tag(name = "问答")
@RestController
@RequiredArgsConstructor
public class ChatController {

    private final ChatService chatService;
    private final RetrievalService retrievalService;
    private final KbAccessService kbAccessService;
    private final KbPermissionService permissionService;
    private final com.kb.common.util.RateLimiter rateLimiter;
    @Qualifier("llmExecutor")
    private final Executor llmExecutor;

    @Operation(summary = "会话列表")
    @GetMapping("/api/chat/sessions")
    public Result<List<ChatDtos.SessionVO>> sessions(@RequestParam(required = false) Long kbId,
            @RequestParam(required = false) Integer days) {
        return Result.success(chatService.sessions(kbId, days));
    }

    @Operation(summary = "新建会话")
    @PostMapping("/api/chat/sessions")
    public Result<ChatDtos.SessionVO> create(@Valid @RequestBody ChatDtos.SessionCreate req) {
        rateLimiter.check("session-create", permissionService.currentUserIdOrThrow(), 10, "建会话过于频繁");
        return Result.success(chatService.createSession(req));
    }

    @Operation(summary = "删除会话")
    @DeleteMapping("/api/chat/sessions/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        chatService.deleteSession(id);
        return Result.success();
    }

    @Operation(summary = "历史消息")
    @GetMapping("/api/chat/sessions/{id}/messages")
    public Result<List<ChatDtos.MessageVO>> messages(@PathVariable Long id) {
        return Result.success(chatService.messages(id));
    }

    @Operation(summary = "知识库推荐问题（切库联动 + 定时轮换数据源）")
    @GetMapping("/api/chat/suggestions")
    public Result<List<String>> suggestions(@RequestParam Long kbId) {
        // 每次可能触发 LLM 生成，按用户限流防刷额度
        chatService.checkSuggestRateLimit(com.kb.security.SecurityContext.getUserId());
        return Result.success(chatService.suggestQuestions(kbId));
    }

    @PostMapping("/api/chat/messages/{id}/feedback")
    public Result<Void> feedback(@PathVariable Long id, @Valid @RequestBody ChatDtos.FeedbackRequest req) {
        chatService.feedback(id, req.getFeedback(), req.getReason(), req.getNote());
        return Result.success();
    }

    @Operation(summary = "混合检索调试")
    @PostMapping("/api/kb/{kbId}/retrieve")
    public Result<List<SearchHit>> retrieve(@PathVariable Long kbId, @Valid @RequestBody ChatDtos.RetrieveRequest req) {
        kbAccessService.requireRead(kbId);
        // 每次触发 embedding 调用，按用户限流
        chatService.checkRetrieveRateLimit(com.kb.security.SecurityContext.getUserId());
        int top = 5;
        if (req.getTopK() != null) {
            if (req.getTopK() < 1 || req.getTopK() > 20) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "topK 需在 1~20，收到 " + req.getTopK());
            }
            top = req.getTopK();
        }
        // 先取 top*3 候选再过滤去重后截断——碎片/重叠命中被剔除后由后续候选补位（否则 top 位被占、实际返回不足）
        List<SearchHit> hits = retrievalService.search(kbId, req.getQuery(), 20, 60, top * 3, true, false);
        List<SearchHit> filtered = retrievalService.dedupeForDebug(hits);
        if (filtered.size() > top) {
            filtered = new ArrayList<>(filtered.subList(0, top));
        }
        return Result.success(filtered);
    }

    @Operation(summary = "流式问答")
    @PostMapping(value = "/api/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@Valid @RequestBody ChatDtos.StreamRequest req) {
        Long userId = permissionService.currentUserIdOrThrow();
        kbAccessService.requireRead(req.getKbId());
        chatService.checkRateLimit(userId);
        if (!chatService.tryAcquireStreamSlot(userId)) {
            throw new BusinessException(ErrorCode.RATE_LIMITED, "同时进行的对话数已达上限，请等待当前回答结束后再试");
        }
        String role = com.kb.security.SecurityContext.getRole();
        String username = com.kb.security.SecurityContext.getUsername();
        SseEmitter emitter = new SseEmitter(180_000L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        emitter.onCompletion(() -> cancelled.set(true));
        emitter.onTimeout(() -> cancelled.set(true));
        emitter.onError(ex -> cancelled.set(true));
        try {
            llmExecutor.execute(() -> chatService.stream(userId, username, role, req, emitter, cancelled));
        } catch (RejectedExecutionException ex) {
            chatService.releaseStreamSlot(userId);
            try {
                emitter.send(SseEmitter.event().name("error").data("{\"message\":\"系统繁忙，请稍后重试\"}"));
                emitter.complete();
            } catch (Exception sendEx) {
                emitter.completeWithError(sendEx);
            }
        }
        return emitter;
    }
}
