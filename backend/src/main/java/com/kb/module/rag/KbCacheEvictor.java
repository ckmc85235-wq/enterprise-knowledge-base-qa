package com.kb.module.rag;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class KbCacheEvictor {

    private final StringRedisTemplate redisTemplate;

    /** 必须与 ChatService.CACHE_KEY_PREFIX 保持一致（当前 kb:cache:v2:） */
    private static final String CACHE_KEY_PREFIX = "kb:cache:v2:";

    public void evict(Long kbId) {
        if (kbId == null) {
            return;
        }
        try {
            redisTemplate.delete(CACHE_KEY_PREFIX + kbId);
        } catch (Exception e) {
            log.warn("evict qa cache failed, kbId={}: {}", kbId, e.getMessage());
        }
    }
}
