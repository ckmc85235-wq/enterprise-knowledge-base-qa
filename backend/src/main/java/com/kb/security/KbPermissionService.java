package com.kb.security;

import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class KbPermissionService {

    public void requireLogin() {
        Long userId = SecurityContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
    }

    public Long currentUserIdOrThrow() {
        Long userId = SecurityContext.getUserId();
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    public boolean isAdmin() {
        return SecurityContext.isAdmin();
    }

    public void requireAdmin() {
        if (!isAdmin()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "需要管理员权限");
        }
    }

    /** 仅知识库拥有者或系统管理员：用于删库等不可逆操作，KB_ADMIN 成员不适用 */
    public void requireOwner(Long kbOwnerId) {
        if (isAdmin()) {
            return;
        }
        Long userId = currentUserIdOrThrow();
        if (kbOwnerId == null || !userId.equals(kbOwnerId)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "只有知识库所有者可以执行该操作");
        }
    }

    public boolean canAccessKb(Long kbOwnerId, String memberRole) {
        if (isAdmin()) {
            return true;
        }
        Long userId = SecurityContext.getUserId();
        if (userId == null) {
            return false;
        }
        if (userId.equals(kbOwnerId)) {
            return true;
        }
        return memberRole != null && !memberRole.isEmpty();
    }

    public void requireKbAccess(Long kbOwnerId, String memberRole) {
        if (!canAccessKb(kbOwnerId, memberRole)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "没有该知识库的访问权限");
        }
    }

    public boolean canManageKb(Long kbOwnerId, String memberRole) {
        if (isAdmin()) {
            return true;
        }
        Long userId = SecurityContext.getUserId();
        if (userId == null) {
            return false;
        }
        if (userId.equals(kbOwnerId)) {
            return true;
        }
        return "KB_ADMIN".equals(memberRole);
    }

    public boolean canEditKb(Long kbOwnerId, String memberRole) {
        if (canManageKb(kbOwnerId, memberRole)) {
            return true;
        }
        return "EDITOR".equals(memberRole);
    }

    public void requireEditKb(Long kbOwnerId, String memberRole) {
        if (!canEditKb(kbOwnerId, memberRole)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "没有该知识库的编辑权限");
        }
    }

    public void requireKbManage(Long kbOwnerId, String memberRole) {
        if (!canManageKb(kbOwnerId, memberRole)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "没有该知识库的管理权限");
        }
    }
}
