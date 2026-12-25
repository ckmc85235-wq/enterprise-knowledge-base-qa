package com.kb.common.util;

import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * 通用按用户限流器（固定窗口，1 分钟）。
 * 计数器放 Redis，多实例部署天然共享；Redis 不可用时跳过限流而非阻断业务。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimiter {

    private final StringRedisTemplate redisTemplate;

    private static final String KEY_PREFIX = "kb:rl:";

    /**
     * @param scene   场景标识（区分计数器，如 export / retrieve）
     * @param userId  用户 ID，null 时跳过
     * @param limit   每分钟上限
     * @param message 超限提示
     */
    /** INCR 与 TTL 必须原子完成：先 INCR 再 EXPIRE，若 EXPIRE 失败会留下永不过期的计数器，用户被永久限流 */
    private static final RedisScript<Long> INC_WITH_TTL = new DefaultRedisScript<>(
            "local c = redis.call('INCR', KEYS[1]) " +
            "if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end " +
            "return c", Long.class);

    public Long incr(String key, Duration ttl) {
        try {
            return redisTemplate.execute(INC_WITH_TTL, List.of(key), String.valueOf(ttl.toMillis()));
        } catch (Exception e) {
            log.warn("rate limit skipped ({}): {}", key, e.getMessage());
            return null;
        }
    }


    /** 字符串维度（IP 等）限流：不经过 hashCode，避免 32 位碰撞把不同来源并到同一个计数器 */
    public void check(String scene, String key, int limit, String message) {
        if (key == null || key.isBlank()) {
            return;
        }
        Long count = incr(KEY_PREFIX + scene + ":" + key, Duration.ofMinutes(1));
        if (count != null && count > limit) {
            throw new BusinessException(ErrorCode.RATE_LIMITED, message);
        }
    }

    public void check(String scene, Long userId, int limit, String message) {
        if (userId == null) {
            return;
        }
        Long count = incr(KEY_PREFIX + scene + ":" + userId, Duration.ofMinutes(1));
        if (count != null && count > limit) {
            throw new BusinessException(ErrorCode.RATE_LIMITED, message);
        }
    }
}