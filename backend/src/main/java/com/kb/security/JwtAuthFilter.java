package com.kb.security;

import cn.hutool.core.util.StrUtil;
import com.kb.common.api.Result;
import com.kb.common.constant.CommonConstants;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final org.springframework.data.redis.core.StringRedisTemplate redisTemplate;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    private static final List<String> WHITE_LIST = List.of(
            "/auth/login",
            "/auth/register",
            "/auth/refresh",
            "/actuator/health",
            "/actuator/info",
            "/favicon.ico"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();

        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }

        if (isWhiteListed(path)) {
            chain.doFilter(request, response);
            return;
        }

        String authHeader = request.getHeader(CommonConstants.AUTH_HEADER);
        if (StrUtil.isBlank(authHeader) || !authHeader.startsWith(CommonConstants.BEARER_PREFIX)) {
            writeUnauthorized(response, "missing or invalid Authorization header");
            return;
        }

        String token = authHeader.substring(CommonConstants.BEARER_PREFIX.length());
        if (!jwtUtil.validateToken(token)) {
            writeUnauthorized(response, "invalid or expired token");
            return;
        }

        Claims claims;
        Long tokenUserId;
        try {
            claims = jwtUtil.parseToken(token);
            tokenUserId = jwtUtil.getUserId(claims);
        } catch (Exception e) {
            log.warn("JWT filter error: {}", e.getMessage());
            writeUnauthorized(response, "token parse failed");
            return;
        }

        String revokedAt;
        try {
            revokedAt = redisTemplate.opsForValue().get("kb:user:revoked:" + tokenUserId);
        } catch (Exception e) {
            // fail-closed：吊销检查不可用时不能放行，否则已吊销令牌会重新生效。
            // 唯一例外：健康自检端点——诊断工具不能依赖被诊断的对象；
            // JWT 签名已验证，角色取自 claims，不依赖 Redis/MySQL。
            if ("GET".equalsIgnoreCase(request.getMethod())
                    && request.getRequestURI().startsWith("/api/admin/health")) {
                invokeDownstream(request, response, chain, new SecurityContext.LoginUser(
                        tokenUserId,
                        jwtUtil.getUsername(claims),
                        jwtUtil.getRole(claims)
                ));
                return;
            }
            log.warn("token revoke check unavailable, rejecting request: {}", e.getMessage());
            writeUnauthorized(response, "认证服务暂时不可用，请稍后重试");
            return;
        }

        if (revokedAt != null) {
            boolean revoked;
            try {
                revoked = jwtUtil.getIssuedAtSec(claims) < Long.parseLong(revokedAt);
            } catch (NumberFormatException ne) {
                revoked = true;
            }
            if (revoked) {
                writeUnauthorized(response, "token revoked, please login again");
                return;
            }
        }

        SecurityContext.set(new SecurityContext.LoginUser(
                tokenUserId,
                jwtUtil.getUsername(claims),
                jwtUtil.getRole(claims)
        ));
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContext.clear();
        }
    }

    /** 健康端点例外：放行下游，同时保证上下文在返回后一定清理 */
    private void invokeDownstream(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                                  SecurityContext.LoginUser user) throws ServletException, IOException {
        SecurityContext.set(user);
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContext.clear();
        }
    }

    private boolean isWhiteListed(String path) {
        return WHITE_LIST.stream().anyMatch(pattern -> pathMatcher.match(pattern, path));
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        Result<Void> result = Result.error(401, message);
        String json = """
                {"code":%d,"message":"%s","traceId":null,"data":null}
                """.formatted(result.getCode(), result.getMessage());
        response.getWriter().write(json);
        response.getWriter().flush();
    }
}
