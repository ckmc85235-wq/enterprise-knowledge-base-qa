package com.kb.module.kb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.module.kb.entity.KbMember;
import com.kb.module.kb.entity.KnowledgeBase;
import com.kb.module.kb.mapper.KbMemberMapper;
import com.kb.module.kb.mapper.KnowledgeBaseMapper;
import com.kb.security.KbPermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class KbAccessService {

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final KbMemberMapper kbMemberMapper;
    private final KbPermissionService permissionService;

    public KnowledgeBase requireRead(Long kbId) {
        KnowledgeBase kb = mustGet(kbId);
        if (permissionService.isAdmin()) {
            return kb;
        }
        permissionService.requireLogin();
        if ("PUBLIC".equalsIgnoreCase(kb.getVisibility())) {
            return kb;
        }
        permissionService.requireKbAccess(kb.getOwnerId(), memberRole(kbId));
        return kb;
    }

    public KnowledgeBase requireManage(Long kbId) {
        KnowledgeBase kb = mustGet(kbId);
        permissionService.requireKbManage(kb.getOwnerId(), memberRole(kbId));
        return kb;
    }

    public String memberRole(Long kbId) {
        Long userId = permissionService.currentUserIdOrThrow();
        KbMember member = kbMemberMapper.selectOne(new LambdaQueryWrapper<KbMember>()
                .eq(KbMember::getKbId, kbId)
                .eq(KbMember::getUserId, userId)
                .last("LIMIT 1"));
        return member == null ? null : member.getRole();
    }

    public KnowledgeBase requireEditKb(Long kbId) {
        KnowledgeBase kb = mustGet(kbId);
        permissionService.requireEditKb(kb.getOwnerId(), memberRole(kbId));
        return kb;
    }

    public KnowledgeBase mustGet(Long kbId) {
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        return kb;
    }
}
