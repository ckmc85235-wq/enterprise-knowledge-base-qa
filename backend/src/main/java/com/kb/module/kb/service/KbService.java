package com.kb.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.kb.common.api.ErrorCode;
import com.kb.common.api.PageQuery;
import com.kb.common.api.PageResult;
import com.kb.common.exception.BusinessException;
import com.kb.module.admin.entity.AuditLog;
import com.kb.module.admin.mapper.AuditLogMapper;
import com.kb.module.admin.service.AuditService;
import com.kb.module.auth.entity.User;
import com.kb.module.auth.mapper.UserMapper;
import com.kb.module.chat.entity.ChatMessage;
import com.kb.module.chat.entity.ChatSession;
import com.kb.module.document.entity.KbDocument;
import com.kb.module.document.mapper.KbDocumentMapper;
import com.kb.module.document.storage.FileStorageService;
import com.kb.module.kb.dto.KbDtos;
import com.kb.module.kb.entity.KbMember;
import com.kb.module.kb.entity.KnowledgeBase;
import com.kb.module.kb.mapper.KbMemberMapper;
import com.kb.module.kb.mapper.KnowledgeBaseMapper;
import com.kb.module.rag.KbCacheEvictor;
import com.kb.module.rag.lucene.LuceneIndexService;
import com.kb.security.KbPermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class KbService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbMemberMapper kbMemberMapper;
    private final com.kb.module.kb.mapper.KbJoinRequestMapper joinRequestMapper;
    private final KbDocumentMapper documentMapper;
    private final UserMapper userMapper;
    private final KbAccessService kbAccessService;
    private final KbPermissionService permissionService;
    private final AuditService auditService;
    private final LuceneIndexService luceneIndexService;
    private final FileStorageService fileStorageService;
    private final com.kb.module.ingestion.mapper.KbChunkMapper chunkMapper;
    private final com.kb.module.ingestion.mapper.ParseLogMapper parseLogMapper;
    private final com.kb.module.chat.mapper.ChatSessionMapper chatSessionMapper;
    private final com.kb.module.chat.mapper.ChatMessageMapper chatMessageMapper;
    private final AuditLogMapper auditLogMapper;

    @Value("${kb.allow-user-create:true}")
    private boolean kbCreateAllowed;
    private final KbCacheEvictor cacheEvictor;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.beans.factory.annotation.Qualifier("cleanupExecutor")
    private java.util.concurrent.Executor cleanupExecutor;

    public PageResult<KbDtos.KbVO> page(PageQuery query) {
        Long userId = permissionService.currentUserIdOrThrow();
        LambdaQueryWrapper<KnowledgeBase> wrapper = new LambdaQueryWrapper<>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            log.warn("检测到使用 OR + LIKE 进行分页查询，数据量大时可能引发全表扫描");
            wrapper.like(KnowledgeBase::getName, query.getKeyword().trim());
        }
        if (!permissionService.isAdmin()) {
            List<Long> memberIds = kbMemberMapper.selectList(new LambdaQueryWrapper<KbMember>()
                            .eq(KbMember::getUserId, userId))
                    .stream().map(KbMember::getKbId).toList();
            wrapper.and(w -> {
                w.eq(KnowledgeBase::getOwnerId, userId).or().eq(KnowledgeBase::getVisibility, "PUBLIC");
                if (!memberIds.isEmpty()) {
                    w.or().in(KnowledgeBase::getId, memberIds);
                }
            });
        }
        wrapper.orderByDesc(KnowledgeBase::getId);
        Page<KnowledgeBase> page = knowledgeBaseMapper.selectPage(
                new Page<>(query.getPageNum(), query.getPageSize()), wrapper);
        List<KbDtos.KbVO> list = new ArrayList<>();
        for (KnowledgeBase kb : page.getRecords()) {
            list.add(toVO(kb));
        }
        return PageResult.of(page.getTotal(), list);
    }

    public KbDtos.KbVO detail(Long id) {
        return toVO(kbAccessService.requireRead(id));
    }

    @Transactional
    public KbDtos.KbVO create(KbDtos.SaveRequest req) {
        Long userId = permissionService.currentUserIdOrThrow();
        if (!kbCreateAllowed && !permissionService.isAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "知识库创建未开放");
        }
        String name = req.getName().trim();
        assertNameUnique(userId, name, null);
        KnowledgeBase kb = new KnowledgeBase();
        kb.setName(name);
        kb.setDescription(req.getDescription());
        kb.setOwnerId(userId);
        kb.setVisibility(normalizeVisibility(req.getVisibility()));
        kb.setIcon(blankToNull(req.getIcon()));
        kb.setThemeColor(blankToNull(req.getThemeColor()));
        kb.setDeleted(0);
        knowledgeBaseMapper.insert(kb);
        KbMember owner = new KbMember();
        owner.setKbId(kb.getId());
        owner.setUserId(userId);
        owner.setRole("KB_ADMIN");
        kbMemberMapper.insert(owner);
        auditService.log("KB_CREATE", String.valueOf(kb.getId()), kb.getName());
        return toVO(kb);
    }

    @Transactional
    public KbDtos.KbVO update(Long id, KbDtos.SaveRequest req) {
        KnowledgeBase kb = kbAccessService.requireManage(id);
        String name = req.getName().trim();
        assertNameUnique(kb.getOwnerId(), name, id);
        kb.setName(name);
        kb.setDescription(req.getDescription());
        if (req.getVisibility() != null) {
            kb.setVisibility(normalizeVisibility(req.getVisibility()));
        }
        if (req.getIcon() != null) {
            kb.setIcon(blankToNull(req.getIcon()));
        }
        if (req.getThemeColor() != null) {
            kb.setThemeColor(blankToNull(req.getThemeColor()));
        }
        knowledgeBaseMapper.updateById(kb);
        auditService.log("KB_UPDATE", String.valueOf(id), kb.getName());
        return toVO(kb);
    }

    /** 知识库动态：审计事件 + 文档上传 + 近 7 天问答引用，合并后按时间倒序 */
    public List<Map<String, Object>> activities(Long kbId, Integer limit) {
        kbAccessService.requireRead(kbId);
        int cap = limit == null ? 20 : Math.max(1, Math.min(limit, 50));
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        List<Map<String, Object>> out = new ArrayList<>();
        if (kb == null) {
            return out;
        }

        List<AuditLog> logs = auditLogMapper.selectList(new LambdaQueryWrapper<AuditLog>()
                .and(w -> w.eq(AuditLog::getTarget, String.valueOf(kbId))
                        .or().likeRight(AuditLog::getTarget, kbId + ":"))
                .in(AuditLog::getAction, List.of("KB_CREATE", "KB_UPDATE", "KB_MEMBER_ADD", "KB_MEMBER_REMOVE", "KB_JOIN_REVIEW"))
                .orderByDesc(AuditLog::getCreateTime)
                .last("LIMIT " + cap));
        boolean hasCreateLog = false;
        for (AuditLog log : logs) {
            String action = log.getAction() == null ? "" : log.getAction();
            String actor = actorName(log);
            String title;
            String detail = null;
            switch (action) {
                case "KB_CREATE" -> {
                    title = "知识库创建";
                    hasCreateLog = true;
                    detail = kb.getName();
                }
                case "KB_UPDATE" -> title = withActor(actor, "更新了知识库简介");
                case "KB_MEMBER_ADD" -> {
                    String member = memberName(log);
                    title = withActor(actor, member.isBlank() ? "添加了成员" : "添加了成员 " + member);
                    detail = roleText(log.getDetail());
                }
                case "KB_MEMBER_REMOVE" -> {
                    String member = memberName(log);
                    title = withActor(actor, member.isBlank() ? "移除了成员" : "移除了成员 " + member);
                }
                case "KB_JOIN_REVIEW" -> {
                    title = withActor(actor, "处理了加入申请");
                    String d = log.getDetail() == null ? "" : log.getDetail();
                    detail = d.startsWith("approved") ? "已通过" : d.startsWith("rejected") ? "已拒绝" : null;
                }
                default -> title = action;
            }
            out.add(activity(action.toLowerCase(), title, detail, log.getCreateTime()));
        }
        if (!hasCreateLog && kb.getCreateTime() != null) {
            out.add(activity("kb_create", "知识库创建", kb.getName(), kb.getCreateTime()));
        }

        List<KbDocument> docs = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kbId)
                .orderByDesc(KbDocument::getCreateTime)
                .last("LIMIT 30"));
        Map<String, List<KbDocument>> docGroups = new LinkedHashMap<>();
        for (KbDocument doc : docs) {
            String day = doc.getCreateTime() == null ? "" : doc.getCreateTime().toLocalDate().toString();
            String key = day + "#" + (doc.getUploaderId() == null ? 0 : doc.getUploaderId());
            docGroups.computeIfAbsent(key, k -> new ArrayList<>()).add(doc);
        }
        for (List<KbDocument> group : docGroups.values()) {
            int total = group.size();
            long parsed = group.stream()
                    .filter(d -> "PARSED".equals(d.getParseStatus()) || (d.getChunkCount() != null && d.getChunkCount() > 0))
                    .count();
            String title;
            if (parsed == total) {
                title = "新增 " + total + " 篇文档并完成向量化";
            } else if (parsed == 0) {
                title = "新增 " + total + " 篇文档，解析中";
            } else {
                title = "新增 " + total + " 篇文档，" + (total - parsed) + " 篇解析中";
            }
            LocalDateTime time = group.stream()
                    .map(KbDocument::getCreateTime)
                    .filter(Objects::nonNull)
                    .max(LocalDateTime::compareTo)
                    .orElse(null);
            if (time != null) {
                out.add(activity("doc", title, null, time));
            }
        }

        List<ChatSession> sessions = chatSessionMapper.selectList(new LambdaQueryWrapper<ChatSession>()
                .eq(ChatSession::getKbId, kbId)
                .select(ChatSession::getId));
        if (!sessions.isEmpty()) {
            List<Long> sessionIds = sessions.stream().map(ChatSession::getId).toList();
            LocalDateTime since = LocalDateTime.now().minusDays(7);
            Long count = chatMessageMapper.selectCount(new LambdaQueryWrapper<ChatMessage>()
                    .in(ChatMessage::getSessionId, sessionIds)
                    .eq(ChatMessage::getRole, "ASSISTANT")
                    .ge(ChatMessage::getCreateTime, since));
            if (count != null && count > 0) {
                ChatMessage last = chatMessageMapper.selectOne(new LambdaQueryWrapper<ChatMessage>()
                        .in(ChatMessage::getSessionId, sessionIds)
                        .eq(ChatMessage::getRole, "ASSISTANT")
                        .orderByDesc(ChatMessage::getCreateTime)
                        .last("LIMIT 1"));
                Map<String, Object> chatEvent = activity("chat", "智能问答引用了该库 " + count + " 次", null,
                        last == null ? LocalDateTime.now() : last.getCreateTime());
                chatEvent.put("timeLabel", "近 7 天");
                out.add(chatEvent);
            }
        }

        out.sort(Comparator.comparing((Map<String, Object> m) -> (LocalDateTime) m.get("time"),
                Comparator.nullsLast(Comparator.reverseOrder())));
        return out.size() > cap ? new ArrayList<>(out.subList(0, cap)) : out;
    }

    private Map<String, Object> activity(String type, String title, String detail, LocalDateTime time) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", type);
        item.put("title", title);
        item.put("detail", detail);
        item.put("time", time);
        return item;
    }

    private String actorName(AuditLog log) {
        if (log.getUserId() == null) {
            return "";
        }
        User user = userMapper.selectById(log.getUserId());
        if (user == null) {
            return "";
        }
        return user.getRealName() == null || user.getRealName().isBlank() ? user.getUsername() : user.getRealName();
    }

    private String withActor(String actor, String text) {
        return actor == null || actor.isBlank() ? text : actor + " " + text;
    }

    private String roleText(String role) {
        if (role == null) {
            return null;
        }
        return switch (role) {
            case "VIEWER" -> "只读";
            case "EDITOR" -> "编辑者";
            case "KB_ADMIN" -> "管理员";
            default -> role;
        };
    }

    private String memberName(AuditLog log) {
        String target = log.getTarget();
        if (target == null || !target.contains(":")) {
            return "";
        }
        try {
            User user = userMapper.selectById(Long.parseLong(target.split(":", 2)[1]));
            if (user == null) {
                return "";
            }
            return user.getRealName() == null || user.getRealName().isBlank() ? user.getUsername() : user.getRealName();
        } catch (Exception e) {
            return "";
        }
    }

    private String parseStatusText(String status) {
        if (status == null) {
            return "解析中";
        }
        return switch (status) {
            case "PARSED" -> "已完成解析";
            case "FAILED" -> "解析失败";
            case "TRUNCATED" -> "内容已截断";
            default -> "解析中";
        };
    }

    /** 同一 owner 下知识库名不可重复（不同用户允许同名）；excludeId 用于更新时排除自身 */
    private void assertNameUnique(Long ownerId, String name, Long excludeId) {
        LambdaQueryWrapper<KnowledgeBase> w = new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getOwnerId, ownerId)
                .eq(KnowledgeBase::getName, name)
                .eq(KnowledgeBase::getDeleted, 0);
        if (excludeId != null) {
            w.ne(KnowledgeBase::getId, excludeId);
        }
        Long dup = knowledgeBaseMapper.selectCount(w);
        if (dup != null && dup > 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "您已有同名知识库：" + name);
        }
    }

    @Transactional
    public void delete(Long id) {
        KnowledgeBase kb = kbAccessService.mustGet(id);
        // 删库不可逆：只允许 owner 或系统管理员，KB_ADMIN 成员不可
        permissionService.requireOwner(kb.getOwnerId());
        List<KbDocument> docs = documentMapper.selectList(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, id).isNotNull(KbDocument::getObjectName));
        // 先删会话消息再删会话：消息内容含文档片段，残留等于删库没删干净
        int msgCount = chatMessageMapper.forceDeleteByKbId(id);
        int sesCount = chatSessionMapper.forceDeleteByKbId(id);
        log.info("级联删除清理: kbId={}, 删除会话数={}, 删除消息数={}", id, sesCount, msgCount);
        knowledgeBaseMapper.deleteById(id);
        // 软删前清空指纹，避免同库同文件"上传→删库→再上传"撞唯一索引 uk_kb_hash
        documentMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<KbDocument>()
                .eq(KbDocument::getKbId, id)
                .set(KbDocument::getContentHash, null));
        documentMapper.delete(new LambdaQueryWrapper<KbDocument>().eq(KbDocument::getKbId, id));
        kbMemberMapper.delete(new LambdaQueryWrapper<KbMember>().eq(KbMember::getKbId, id));
        chunkMapper.delete(new LambdaQueryWrapper<com.kb.module.ingestion.entity.KbChunk>()
                .eq(com.kb.module.ingestion.entity.KbChunk::getKbId, id));
        parseLogMapper.delete(new LambdaQueryWrapper<com.kb.module.ingestion.entity.ParseLog>()
                .eq(com.kb.module.ingestion.entity.ParseLog::getKbId, id));
        auditService.log("KB_DELETE", String.valueOf(id), kb.getName());

        // 物理清理（Lucene / MinIO / 缓存）绝不能留在事务里：MinIO 不可达时单次重试链最坏 30s+，
        // 会把数据库连接一直占住。改为提交后异步执行，连接立即归还连接池。
        List<String> objectNames = new ArrayList<>();
        for (KbDocument doc : docs) {
            if (doc.getObjectName() != null) {
                objectNames.add(doc.getObjectName());
            }
        }
        Runnable cleanup = () -> {
            try {
                luceneIndexService.deleteKnowledgeBase(id);
            } catch (Exception e) {
                log.warn("lucene delete failed, kbId={}", id, e);
            }
            for (String objectName : objectNames) {
                deleteObjectWithRetry(objectName);
            }
            cacheEvictor.evict(id);
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanupExecutor.execute(cleanup);
                }
            });
        } else {
            cleanupExecutor.execute(cleanup);
        }
    }

    private void deleteObjectWithRetry(String objectName) {
        Exception last = null;
        for (int i = 0; i < 3; i++) {
            try {
                fileStorageService.delete(objectName);
                return;
            } catch (Exception e) {
                last = e;
                try {
                    Thread.sleep(200L * (i + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        auditService.log("KB_CLEANUP_FAIL", String.valueOf(objectName), last == null ? null : last.getMessage());
    }

    public List<KbDtos.MemberVO> members(Long kbId) {
        kbAccessService.requireRead(kbId);
        List<KbMember> members = kbMemberMapper.selectList(new LambdaQueryWrapper<KbMember>()
                .eq(KbMember::getKbId, kbId));
        List<KbDtos.MemberVO> list = new ArrayList<>();
        for (KbMember member : members) {
            User user = userMapper.selectById(member.getUserId());
            KbDtos.MemberVO vo = new KbDtos.MemberVO();
            vo.setUserId(member.getUserId());
            vo.setRole(member.getRole());
            if (user != null) {
                vo.setUsername(user.getUsername());
                vo.setRealName(user.getRealName());
            }
            list.add(vo);
        }
        return list;
    }

    @Transactional
    public void addMember(Long kbId, KbDtos.MemberRequest req) {
        KnowledgeBase kb = kbAccessService.requireManage(kbId);
        User user = resolveUser(req);
        if (user.getId().equals(kb.getOwnerId())) {
            throw new BusinessException("不能修改所有者角色");
        }
        String role = switch (req.getRole() == null ? "" : req.getRole()) {
            case "KB_ADMIN" -> "KB_ADMIN";
            case "EDITOR" -> "EDITOR";
            default -> "VIEWER";
        };
        // KB_ADMIN 等同管理权，只有 owner（或系统管理员）能授予，防止权限横向扩散
        if ("KB_ADMIN".equals(role) && !permissionService.isAdmin()
                && !permissionService.currentUserIdOrThrow().equals(kb.getOwnerId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有知识库拥有者可以授予 KB_ADMIN");
        }
        KbMember existing = kbMemberMapper.selectOne(new LambdaQueryWrapper<KbMember>()
                .eq(KbMember::getKbId, kbId)
                .eq(KbMember::getUserId, user.getId())
                .last("LIMIT 1"));
        if (existing == null) {
            KbMember member = new KbMember();
            member.setKbId(kbId);
            member.setUserId(user.getId());
            member.setRole(role);
            kbMemberMapper.insert(member);
        } else {
            existing.setRole(role);
            kbMemberMapper.updateById(existing);
        }
        auditService.log("KB_MEMBER_ADD", kbId + ":" + user.getId(), role);
    }

    public void applyJoin(Long kbId, String reason) {
        KnowledgeBase kb = kbAccessService.mustGet(kbId);
        Long userId = permissionService.currentUserIdOrThrow();
        if (userId.equals(kb.getOwnerId())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能申请加入自己创建的知识库");
        }
        if (kbMemberMapper.selectOne(new LambdaQueryWrapper<KbMember>()
                .eq(KbMember::getKbId, kbId).eq(KbMember::getUserId, userId).last("LIMIT 1")) != null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "你已经是该知识库成员");
        }
        com.kb.module.kb.entity.KbJoinRequest req = joinRequestMapper.selectOne(
                new LambdaQueryWrapper<com.kb.module.kb.entity.KbJoinRequest>()
                        .eq(com.kb.module.kb.entity.KbJoinRequest::getKbId, kbId)
                        .eq(com.kb.module.kb.entity.KbJoinRequest::getUserId, userId)
                        .last("LIMIT 1"));
        if (req != null && "PENDING".equals(req.getStatus())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "已提交过申请，等待审批");
        }
        if (req == null) {
            req = new com.kb.module.kb.entity.KbJoinRequest();
            req.setKbId(kbId);
            req.setUserId(userId);
        }
        req.setReason(reason == null ? "" : reason.trim());
        req.setStatus("PENDING");
        req.setCreateTime(java.time.LocalDateTime.now());
        req.setReviewTime(null);
        req.setReviewerId(null);
        if (req.getId() == null) {
            joinRequestMapper.insert(req);
        } else {
            joinRequestMapper.updateById(req);
        }
        auditService.log("KB_JOIN_APPLY", String.valueOf(kbId), userMapper.selectById(userId).getUsername());
    }

    public List<Map<String, Object>> myJoinRequests() {
        Long userId = permissionService.currentUserIdOrThrow();
        List<com.kb.module.kb.entity.KbJoinRequest> rows = joinRequestMapper.selectList(
                new LambdaQueryWrapper<com.kb.module.kb.entity.KbJoinRequest>()
                        .eq(com.kb.module.kb.entity.KbJoinRequest::getUserId, userId)
                        .orderByDesc(com.kb.module.kb.entity.KbJoinRequest::getId));
        List<Map<String, Object>> list = new ArrayList<>();
        for (com.kb.module.kb.entity.KbJoinRequest r : rows) {
            KnowledgeBase kb = knowledgeBaseMapper.selectById(r.getKbId());
            if (kb == null) {
                continue;
            }
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("kbId", r.getKbId());
            m.put("kbName", kb.getName());
            m.put("status", r.getStatus());
            m.put("reason", r.getReason());
            m.put("createTime", r.getCreateTime());
            list.add(m);
        }
        return list;
    }

    public List<Map<String, Object>> joinRequests(Long kbId) {
        kbAccessService.requireManage(kbId);
        List<com.kb.module.kb.entity.KbJoinRequest> rows = joinRequestMapper.selectList(
                new LambdaQueryWrapper<com.kb.module.kb.entity.KbJoinRequest>()
                        .eq(com.kb.module.kb.entity.KbJoinRequest::getKbId, kbId)
                        .eq(com.kb.module.kb.entity.KbJoinRequest::getStatus, "PENDING")
                        .orderByDesc(com.kb.module.kb.entity.KbJoinRequest::getId));
        List<Map<String, Object>> list = new ArrayList<>();
        for (com.kb.module.kb.entity.KbJoinRequest r : rows) {
            User user = userMapper.selectById(r.getUserId());
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("userId", r.getUserId());
            m.put("username", user == null ? String.valueOf(r.getUserId()) : user.getUsername());
            m.put("realName", user == null ? "" : user.getRealName());
            m.put("reason", r.getReason());
            m.put("createTime", r.getCreateTime());
            list.add(m);
        }
        return list;
    }

    public void reviewJoin(Long requestId, boolean approve) {
        com.kb.module.kb.entity.KbJoinRequest req = joinRequestMapper.selectById(requestId);
        if (req == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "申请不存在或已处理");
        }
        // 先授权再判状态：避免未授权者用 requestId 探测申请是否存在/已处理
        kbAccessService.requireManage(req.getKbId());
        if (!"PENDING".equals(req.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "申请不存在或已处理");
        }
        req.setStatus(approve ? "APPROVED" : "REJECTED");
        req.setReviewTime(java.time.LocalDateTime.now());
        req.setReviewerId(permissionService.currentUserIdOrThrow());
        joinRequestMapper.updateById(req);
        if (approve) {
            if (kbMemberMapper.selectOne(new LambdaQueryWrapper<KbMember>()
                    .eq(KbMember::getKbId, req.getKbId())
                    .eq(KbMember::getUserId, req.getUserId())
                    .last("LIMIT 1")) == null) {
                KbMember member = new KbMember();
                member.setKbId(req.getKbId());
                member.setUserId(req.getUserId());
                member.setRole("VIEWER");
                kbMemberMapper.insert(member);
            }
        }
        auditService.log("KB_JOIN_REVIEW", String.valueOf(req.getKbId()),
                (approve ? "approved " : "rejected ") + req.getUserId());
    }

    @Transactional
    public void removeMember(Long kbId, Long userId) {
        KnowledgeBase kb = kbAccessService.requireManage(kbId);
        if (userId.equals(kb.getOwnerId())) {
            throw new BusinessException("不能移除所有者");
        }
        kbMemberMapper.delete(new LambdaQueryWrapper<KbMember>()
                .eq(KbMember::getKbId, kbId)
                .eq(KbMember::getUserId, userId));
        auditService.log("KB_MEMBER_REMOVE", kbId + ":" + userId, null);
    }

    private User resolveUser(KbDtos.MemberRequest req) {
        User user = null;
        if (req.getUserId() != null) {
            user = userMapper.selectById(req.getUserId());
        } else if (req.getUsername() != null && !req.getUsername().isBlank()) {
            user = userMapper.selectOne(new LambdaQueryWrapper<User>()
                    .eq(User::getUsername, req.getUsername().trim())
                    .last("LIMIT 1"));
        }
        if (user == null) {
            throw new BusinessException(ErrorCode.USER_NOT_FOUND);
        }
        return user;
    }

    private KbDtos.KbVO toVO(KnowledgeBase kb) {
        KbDtos.KbVO vo = new KbDtos.KbVO();
        vo.setId(kb.getId());
        vo.setName(kb.getName());
        vo.setDescription(kb.getDescription());
        vo.setOwnerId(kb.getOwnerId());
        vo.setVisibility(kb.getVisibility());
        vo.setIcon(kb.getIcon());
        vo.setThemeColor(kb.getThemeColor());
        vo.setCreateTime(kb.getCreateTime());
        vo.setUpdateTime(kb.getUpdateTime());
        User owner = userMapper.selectById(kb.getOwnerId());
        if (owner != null) {
            vo.setOwnerName(owner.getRealName() != null ? owner.getRealName() : owner.getUsername());
        }
        vo.setDocumentCount(documentMapper.selectCount(new LambdaQueryWrapper<KbDocument>()
                .eq(KbDocument::getKbId, kb.getId())));
        Long userId = com.kb.security.SecurityContext.getUserId();
        if (userId != null && userId.equals(kb.getOwnerId())) {
            vo.setMyRole("OWNER");
        } else if (permissionService.isAdmin()) {
            vo.setMyRole("ADMIN");
        } else if (userId != null) {
            KbMember member = kbMemberMapper.selectOne(new LambdaQueryWrapper<KbMember>()
                    .eq(KbMember::getKbId, kb.getId())
                    .eq(KbMember::getUserId, userId)
                    .last("LIMIT 1"));
            vo.setMyRole(member == null ? "PUBLIC" : member.getRole());
        }
        return vo;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String normalizeVisibility(String visibility) {
        return "PUBLIC".equalsIgnoreCase(visibility) ? "PUBLIC" : "PRIVATE";
    }

    /** 我管理的库（ADMIN 全部；其余为 owner 或 KB_ADMIN）的待审批加入申请——通知铃铛数据源 */
    public List<Map<String, Object>> pendingJoinRequests() {
        Long userId = permissionService.currentUserIdOrThrow();
        List<Long> manageableKbIds = new ArrayList<>();
        if (permissionService.isAdmin()) {
            knowledgeBaseMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                            .select(KnowledgeBase::getId))
                    .forEach(kb -> manageableKbIds.add(kb.getId()));
        } else {
            knowledgeBaseMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                            .eq(KnowledgeBase::getOwnerId, userId)
                            .select(KnowledgeBase::getId))
                    .forEach(kb -> manageableKbIds.add(kb.getId()));
            kbMemberMapper.selectList(new LambdaQueryWrapper<com.kb.module.kb.entity.KbMember>()
                            .eq(com.kb.module.kb.entity.KbMember::getUserId, userId)
                            .eq(com.kb.module.kb.entity.KbMember::getRole, "KB_ADMIN")
                            .select(com.kb.module.kb.entity.KbMember::getKbId))
                    .forEach(m -> manageableKbIds.add(m.getKbId()));
        }
        if (manageableKbIds.isEmpty()) {
            return List.of();
        }
        List<com.kb.module.kb.entity.KbJoinRequest> rows = joinRequestMapper.selectList(
                new LambdaQueryWrapper<com.kb.module.kb.entity.KbJoinRequest>()
                        .in(com.kb.module.kb.entity.KbJoinRequest::getKbId, manageableKbIds)
                        .eq(com.kb.module.kb.entity.KbJoinRequest::getStatus, "PENDING")
                        .orderByDesc(com.kb.module.kb.entity.KbJoinRequest::getCreateTime));
        List<Map<String, Object>> list = new ArrayList<>();
        for (com.kb.module.kb.entity.KbJoinRequest r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("requestId", r.getId());
            m.put("kbId", r.getKbId());
            KnowledgeBase kb = knowledgeBaseMapper.selectById(r.getKbId());
            m.put("kbName", kb == null ? "" : kb.getName());
            com.kb.module.auth.entity.User user = userMapper.selectById(r.getUserId());
            m.put("userId", r.getUserId());
            m.put("username", user == null ? String.valueOf(r.getUserId()) : user.getUsername());
            m.put("realName", user == null ? "" : user.getRealName());
            m.put("reason", r.getReason());
            m.put("createTime", r.getCreateTime());
            list.add(m);
        }
        return list;
    }
}
