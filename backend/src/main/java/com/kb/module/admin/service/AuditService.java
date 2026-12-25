package com.kb.module.admin.service;

import com.kb.module.admin.entity.AuditLog;
import com.kb.module.admin.mapper.AuditLogMapper;
import com.kb.security.SecurityContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    private final AuditLogMapper auditLogMapper;

    public void log(String action, String target, String detail) {
        try {
            AuditLog row = new AuditLog();
            row.setUserId(SecurityContext.getUserId());
            row.setAction(action);
            row.setTarget(target);
            row.setDetail(clip(detail));
            row.setCreateTime(LocalDateTime.now());
            auditLogMapper.insert(row);
        } catch (Exception e) {
            log.warn("audit write failed: {}", e.getMessage());
        }
    }

    private String clip(String detail) {
        if (detail == null) {
            return null;
        }
        return detail.length() > 1000 ? detail.substring(0, 1000) : detail;
    }
}
