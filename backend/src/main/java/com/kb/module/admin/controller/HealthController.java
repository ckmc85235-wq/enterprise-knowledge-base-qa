package com.kb.module.admin.controller;

import com.kb.common.api.Result;
import io.minio.BucketExistsArgs;
import io.minio.MinioClient;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 依赖健康自检：MySQL / Redis / MinIO 三探针，各自独立超时互不阻塞。
 * 管理员专用（H2 可见性修复——依赖挂了不再"功能静默失灵"）。
 * 语义约定：HTTP 恒为 200（"查询健康状态"这个动作本身成功），降级由 body 的 degraded 字段表达。
 */
@Tag(name = "健康自检")
@Slf4j
@RestController
@RequestMapping("/api/admin/health")
@RequiredArgsConstructor
public class HealthController {

    private final DataSource dataSource;
    private final RedisConnectionFactory redisConnectionFactory;
    private final MinioClient minioClient;
    private final com.kb.security.KbPermissionService permissionService;

    /** 与 StorageProperties(minio.*) 对齐，配置不一致时避免误报 */
    @Value("${minio.bucket:kb-documents}")
    private String minioBucket;

    @Operation(summary = "三依赖健康探测")
    @GetMapping
    public Result<Map<String, Object>> health() {
        permissionService.requireAdmin();
        Map<String, Object> probes = new LinkedHashMap<>();
        boolean mysql = probe("mysql", () -> {
            try (Connection conn = dataSource.getConnection()) {
                return conn.isValid(2);
            }
        });
        boolean redis = probe("redis", () -> {
            // RedisConnection 必须 close，否则 30s 轮询会耗尽 Lettuce 连接池
            try (RedisConnection conn = redisConnectionFactory.getConnection()) {
                conn.ping();
                return true;
            }
        });
        boolean minio = probe("minio", () ->
                minioClient.bucketExists(BucketExistsArgs.builder().bucket(minioBucket).build()));

        probes.put("mysql", mysql);
        probes.put("redis", redis);
        probes.put("minio", minio);
        probes.put("degraded", !(mysql && redis && minio));
        probes.put("timestamp", System.currentTimeMillis());
        return Result.success(probes);
    }

    /** 启动就绪检查：三项探测，不可用则显式告警（不做启动失败，避免开发不便） */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        boolean mysql = probeQuiet("mysql");
        boolean redis = probeQuiet("redis");
        boolean minio = probeQuiet("minio");
        if (!(mysql && redis && minio)) {
            log.error("依赖健康告警 —— mysql={} redis={} minio={}：部分依赖不可用，相关功能将失败，请检查基础设施",
                    mysql, redis, minio);
        } else {
            log.info("依赖健康自检通过：mysql/redis/minio 全部可用");
        }
    }

    private boolean probeQuiet(String name) {
        try {
            return switch (name) {
                case "mysql" -> {
                    try (Connection conn = dataSource.getConnection()) {
                        yield conn.isValid(2);
                    }
                }
                case "redis" -> {
                    try (RedisConnection conn = redisConnectionFactory.getConnection()) {
                        conn.ping();
                        yield true;
                    }
                }
                default -> minioClient.bucketExists(BucketExistsArgs.builder().bucket(minioBucket).build());
            };
        } catch (Exception e) {
            return false;
        }
    }

    private boolean probe(String name, Probe action) {
        long start = System.currentTimeMillis();
        try {
            boolean ok = action.check();
            log.debug("health probe {} → {} ({}ms)", name, ok, System.currentTimeMillis() - start);
            return ok;
        } catch (Exception e) {
            log.warn("health probe {} failed ({}ms): {}", name, System.currentTimeMillis() - start, e.getMessage());
            return false;
        }
    }

    @FunctionalInterface
    private interface Probe {
        boolean check() throws Exception;
    }
}
