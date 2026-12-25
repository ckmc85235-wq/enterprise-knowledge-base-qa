package com.kb.module.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.module.auth.entity.RefreshToken;
import com.kb.module.auth.entity.User;
import com.kb.module.auth.mapper.RefreshTokenMapper;
import com.kb.module.auth.mapper.UserMapper;
import com.kb.security.JwtUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * 双令牌模型：访问令牌短有效期（2h，JWT 无状态）+ 刷新令牌长有效期（7d，入库可吊销）。
 * 刷新令牌一次性使用（轮换），旧令牌被复用时判定为泄露，吊销该用户全部令牌。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenService {

    private final RefreshTokenMapper refreshTokenMapper;
    private final UserMapper userMapper;
    private final JwtUtil jwtUtil;

    private static final long REFRESH_TTL_DAYS = 7;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 登录成功后签发双令牌 */
    @Transactional
    public Map<String, Object> issueTokens(User user) {
        String accessToken = jwtUtil.createToken(user.getId(), user.getUsername(), user.getRole());
        String refreshToken = createRefreshToken(user.getId());
        Map<String, Object> m = new HashMap<>();
        m.put("token", accessToken);
        m.put("refreshToken", refreshToken);
        m.put("expiresIn", jwtUtil.getAccessTtlSeconds());
        return m;
    }

    /** 生成并入库刷新令牌（返回明文，仅此一次） */
    private String createRefreshToken(Long userId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String plain = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        RefreshToken row = new RefreshToken();
        row.setUserId(userId);
        row.setTokenHash(sha256(plain));
        row.setExpiresAt(LocalDateTime.now().plusDays(REFRESH_TTL_DAYS));
        row.setRevoked(0);
        row.setCreateTime(LocalDateTime.now());
        refreshTokenMapper.insert(row);
        return plain;
    }

    /** 用刷新令牌换新的访问令牌（轮换：旧令牌立即失效） */
    /**
     * 用刷新令牌换新的访问令牌（轮换：旧令牌立即失效）。
     * noRollbackFor：重放检测必须让"吊销全部"真正落库，不能被随后的 401 异常回滚。
     */
    @Transactional(noRollbackFor = BusinessException.class)
    public Map<String, Object> refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少刷新令牌");
        }
        String hash = sha256(refreshToken);
        RefreshToken row = refreshTokenMapper.selectOne(new LambdaQueryWrapper<RefreshToken>()
                .eq(RefreshToken::getTokenHash, hash)
                .last("LIMIT 1"));
        if (row == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "刷新令牌无效");
        }
        // 重放检测：已吊销的令牌被再次使用，视为泄露，吊销该用户全部令牌
        // 注意：必须用独立事务提交吊销，否则本方法的 @Transactional 会因抛异常而回滚，吊销失效
        if (row.getRevoked() != null && row.getRevoked() == 1) {
            log.warn("refresh token replay detected, revoking all tokens of user {}", row.getUserId());
            revokeAllForReplay(row.getUserId());
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "刷新令牌已失效，请重新登录");
        }
        if (row.getExpiresAt() == null || row.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "刷新令牌已过期，请重新登录");
        }
        User user = userMapper.selectById(row.getUserId());
        if (user == null || (user.getDeleted() != null && user.getDeleted() == 1)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在或已禁用");
        }

        // 轮换：旧令牌标记吊销，签发新令牌。
        // 必须用 CAS（WHERE revoked=0）而不是无条件 updateById：并发下两个请求都会通过上面的校验，
        // 若都无条件更新，则会各自签发一套新令牌，轮换与重放检测同时失效。
        int rotated = refreshTokenMapper.update(null,
                new LambdaUpdateWrapper<RefreshToken>()
                        .eq(RefreshToken::getId, row.getId())
                        .eq(RefreshToken::getRevoked, 0)
                        .set(RefreshToken::getRevoked, 1));
        if (rotated == 0) {
            log.warn("refresh token concurrent reuse detected, revoking all tokens of user {}", row.getUserId());
            revokeAllForReplay(row.getUserId());
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "刷新令牌已失效，请重新登录");
        }

        String newAccess = jwtUtil.createToken(user.getId(), user.getUsername(), user.getRole());
        String newRefresh = createRefreshToken(user.getId());
        Map<String, Object> m = new HashMap<>();
        m.put("token", newAccess);
        m.put("refreshToken", newRefresh);
        m.put("expiresIn", jwtUtil.getAccessTtlSeconds());
        return m;
    }

    /** 登出：吊销该用户全部刷新令牌 */
    @Transactional
    public void revokeAll(Long userId) {
        if (userId == null) {
            return;
        }
        refreshTokenMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RefreshToken>()
                .eq(RefreshToken::getUserId, userId)
                .eq(RefreshToken::getRevoked, 0)
                .set(RefreshToken::getRevoked, 1));
    }

    /**
     * 重放处置：吊销该用户全部未吊销令牌。
     * 外层 refresh 已声明 noRollbackFor=BusinessException，故此处 UPDATE 会正常提交。
     */
    public void revokeAllForReplay(Long userId) {
        refreshTokenMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<RefreshToken>()
                .eq(RefreshToken::getUserId, userId)
                .eq(RefreshToken::getRevoked, 0)
                .set(RefreshToken::getRevoked, 1));
    }

    /** 清理过期令牌（可挂定时任务，当前在登录时顺带清理） */
    public int cleanExpired(Long userId) {
        return refreshTokenMapper.delete(new LambdaQueryWrapper<RefreshToken>()
                .eq(RefreshToken::getUserId, userId)
                .lt(RefreshToken::getExpiresAt, LocalDateTime.now().minusDays(1)));
    }

    private String sha256(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}