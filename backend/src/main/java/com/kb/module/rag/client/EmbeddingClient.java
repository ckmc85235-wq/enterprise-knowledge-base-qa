package com.kb.module.rag.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.config.LlmProperties;
import com.kb.security.SecretResolver;
import com.kb.module.admin.service.ModelConfigService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmbeddingClient {

    private static final int BATCH = 8;
    /** 单次 embed 调用的总预算：超时即中断后续批次，把 ingestion 线程还回去 */
    private static final Duration EMBED_TOTAL_BUDGET = Duration.ofMinutes(10);

    private final WebClient llmWebClient;
    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final ModelConfigService modelConfigService;
    private final SecretResolver secretResolver;

    public boolean available() {
        return secretResolver.embeddingKey() != null;
    }

    public float[] embedQuery(String text) {
        if (!available() || text == null || text.isBlank()) {
            return null;
        }
        try {
            String model = modelConfigService.current().getEmbeddingModel();
            if (model == null || model.isBlank()) {
                model = properties.getSiliconflow().getEmbeddingModel();
            }
            JsonNode data = callQuery(model, List.of(clip(text)));
            if (data == null || !data.isArray() || data.isEmpty()) {
                return null;
            }
            JsonNode emb = data.get(0).get("embedding");
            if (emb == null || !emb.isArray()) {
                return null;
            }
            float[] vector = new float[emb.size()];
            for (int j = 0; j < emb.size(); j++) {
                vector[j] = (float) emb.get(j).asDouble();
            }
            return vector;
        } catch (Exception e) {
            log.warn("query embedding failed, fallback to BM25: {}", e.getMessage());
            return null;
        }
    }

    public List<float[]> embed(List<String> texts) {
        if (!available() || texts == null || texts.isEmpty()) {
            return null;
        }
        String model = modelConfigService.current().getEmbeddingModel();
        if (model == null || model.isBlank()) {
            model = properties.getSiliconflow().getEmbeddingModel();
        }
        float[][] ordered = new float[texts.size()][];
        int failed = 0;
        long deadline = System.currentTimeMillis() + EMBED_TOTAL_BUDGET.toMillis();
        for (int start = 0; start < texts.size(); start += BATCH) {
            if (System.currentTimeMillis() > deadline) {
                log.error("embedding aborted: exceeded {} min budget, {}/{} texts processed",
                        EMBED_TOTAL_BUDGET.toMinutes(), start, texts.size());
                throw new RuntimeException("embedding 总时长超过 " + EMBED_TOTAL_BUDGET.toMinutes()
                        + " 分钟，已中断后续批次（" + start + "/" + texts.size() + "）");
            }
            int end = Math.min(texts.size(), start + BATCH);
            List<String> batch = new ArrayList<>();
            for (int i = start; i < end; i++) {
                batch.add(clip(texts.get(i)));
            }
            JsonNode data = null;
            try {
                data = call(model, batch, Duration.ofSeconds(60));
            } catch (Exception e) {
                log.warn("embedding batch [{},{}) failed: {}", start, end, e.getMessage());
            }
            if (data != null && data.isArray()) {
                for (JsonNode item : data) {
                    int index = item.path("index").asInt(0);
                    JsonNode emb = item.get("embedding");
                    if (emb == null || !emb.isArray()) {
                        continue;
                    }
                    float[] vector = new float[emb.size()];
                    for (int j = 0; j < emb.size(); j++) {
                        vector[j] = (float) emb.get(j).asDouble();
                    }
                    int absolute = start + index;
                    if (absolute >= 0 && absolute < ordered.length) {
                        ordered[absolute] = vector;
                    }
                }
            }
            for (int i = start; i < end; i++) {
                if (ordered[i] == null) {
                    failed++;
                }
            }
        }
        if (failed == texts.size()) {
            log.warn("embedding all {} texts failed, fallback to BM25", texts.size());
            return null;
        }
        if (failed > 0) {
            log.warn("embedding partial failure: {}/{} vectors missing", failed, texts.size());
        }
        List<float[]> result = new ArrayList<>(ordered.length);
        for (float[] vector : ordered) {
            result.add(vector);
        }
        return result;
    }

    private JsonNode callQuery(String model, List<String> batch) throws Exception {
        long start = System.currentTimeMillis();
        try {
            return callOnce(model, batch, Duration.ofSeconds(3));
        } catch (Exception first) {
            long elapsed = System.currentTimeMillis() - start;
            if (elapsed > 1500 || !networkError(first)) {
                throw first;
            }
            log.warn("Network reset detected, retrying embedding query (attempt 2/2, cause={}, elapsed={}ms)",
                    rootMessage(first), elapsed);
            Thread.sleep(200 + ThreadLocalRandom.current().nextInt(100));
            return callOnce(model, batch, Duration.ofSeconds(3));
        }
    }

    private boolean networkError(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 6) {
            if (current instanceof org.springframework.web.reactive.function.client.WebClientResponseException) {
                return false;
            }
            if (current instanceof SocketException || current instanceof ConnectException
                    || current instanceof TimeoutException || current instanceof SocketTimeoutException) {
                return true;
            }
            String name = current.getClass().getName();
            if (name.endsWith("ReadTimeoutException") || name.endsWith("ConnectTimeoutException")
                    || name.endsWith("PrematureCloseException") || name.endsWith("ClosedChannelException")) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null ? current.getClass().getSimpleName() : message;
    }

    private JsonNode callOnce(String model, List<String> batch, Duration timeout) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model);
        payload.put("input", batch);
        payload.put("encoding_format", "float");
        String base = trimSlash(properties.getSiliconflow().getBaseUrl());
        String body = llmWebClient.post()
                .uri(base + "/v1/embeddings")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.embeddingKey())
                .bodyValue(payload)
                .retrieve()
                .bodyToMono(String.class)
                .block(timeout);
        if (body == null) {
            return null;
        }
        return objectMapper.readTree(body).path("data");
    }

    private JsonNode call(String model, List<String> batch, Duration timeout) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model);
        payload.put("input", batch);
        payload.put("encoding_format", "float");
        String base = trimSlash(properties.getSiliconflow().getBaseUrl());
        Exception last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                String body = llmWebClient.post()
                        .uri(base + "/v1/embeddings")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.embeddingKey())
                        .bodyValue(payload)
                        .retrieve()
                        .bodyToMono(String.class)
                        .block(timeout);
                if (body == null) {
                    return null;
                }
                return objectMapper.readTree(body).path("data");
            } catch (Exception e) {
                last = e;
                if (!retryable(e)) {
                    log.warn("embedding call not retryable: {}", e.getMessage());
                    throw e;
                }
                if (attempt == 1) {
                    long backoff = backoffMillis(e);
                    log.warn("embedding call attempt 1 failed ({}), retry after {}ms", e.getMessage(), backoff);
                    Thread.sleep(backoff);
                } else {
                    log.warn("embedding call attempt 2 failed: {}", e.getMessage());
                }
            }
        }
        throw last;
    }

    /** 只重试 429 / 5xx / 超时 / 连接异常；401、400 这类永久性错误重试只会放大问题 */
    private boolean retryable(Exception e) {
        if (e instanceof org.springframework.web.reactive.function.client.WebClientResponseException wcre) {
            int status = wcre.getStatusCode().value();
            return status == 429 || status >= 500;
        }
        if (e instanceof org.springframework.web.reactive.function.client.WebClientRequestException) {
            return true;
        }
        if (e instanceof java.util.concurrent.TimeoutException || e instanceof java.net.SocketTimeoutException) {
            return true;
        }
        return e instanceof IllegalStateException && e.getMessage() != null
                && e.getMessage().toLowerCase().contains("timeout");
    }

    private long backoffMillis(Exception e) {
        if (e instanceof org.springframework.web.reactive.function.client.WebClientResponseException wcre
                && wcre.getStatusCode().value() == 429) {
            return 2000L;
        }
        return 1000L;
    }

    private String clip(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replace('\u0000', ' ').trim();
        return cleaned.length() > 2000 ? cleaned.substring(0, 2000) : cleaned;
    }

    private String trimSlash(String url) {
        if (url == null) {
            return "";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
