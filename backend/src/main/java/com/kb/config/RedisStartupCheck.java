package com.kb.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Component;

/**
 * Redis 启动校验：把"配置错误"从运行期 503 提前到启动期明确失败。
 * <p>
 * 背景：spring.data.redis.password 走 @ConfigurationProperties 绑定，占位符无法解析时
 * Spring 会保留字面量 "${REDIS_PASSWORD}" 当密码（不像 @Value 那样抛异常），
 * 导致后端能启动但所有 Redis 操作 WRONGPASS，接口表现为 503，排查成本极高。
 * 这里在启动阶段显式 ping 一次，失败即中止启动并给出可执行提示。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RedisStartupCheck {

    private final RedisConnectionFactory redisConnectionFactory;

    @Value("${spring.data.redis.password:}")
    private String redisPassword;

    @Value("${spring.data.redis.host:127.0.0.1}")
    private String host;

    @Value("${spring.data.redis.port:6379}")
    private int port;

    @PostConstruct
    public void verify() {
        if (redisPassword != null && redisPassword.trim().startsWith("${")) {
            throw new IllegalStateException(
                    "Redis 密码占位符未解析（当前值 " + redisPassword + "）。"
                    + "请在环境变量中设置 REDIS_PASSWORD，或在 IDEA Run Configuration 的 Environment variables 中配置。");
        }
        try (RedisConnection conn = redisConnectionFactory.getConnection()) {
            String pong = conn.ping();
            log.info("Redis 启动校验通过：{}:{} PONG", host, port);
            if (!"PONG".equalsIgnoreCase(pong)) {
                log.warn("Redis ping 返回异常值: {}", pong);
            }
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Redis 连接/认证失败（" + host + ":" + port + "）：" + e.getMessage()
                    + "。请确认 Redis 已启动且密码与 REDIS_PASSWORD 一致"
                    + "（可用 D:\\Redis-8.4.0-Windows-x64-msys2\\start-redis.bat 启动）。", e);
        }
    }
}
