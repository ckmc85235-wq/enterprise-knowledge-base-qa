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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeoutException;

@Slf4j
@Service
@RequiredArgsConstructor
public class RerankClient {

    private final WebClient llmWebClient;
    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final ModelConfigService modelConfigService;
    private final SecretResolver secretResolver;

    public boolean available() {
        return secretResolver.rerankKey() != null;
    }

    /**
     * @return 原下标按相关性降序；失败返回 null，调用方保持原顺序。
     */
    public List<ScoredIndex> rerank(String query, List<String> documents, int topN) {
        if (!available() || documents == null || documents.isEmpty()) {
            return null;
        }
        try {
            String model = modelConfigService.current().getRerankModel();
            if (model == null || model.isBlank()) {
                model = properties.getSiliconflow().getRerankModel();
            }
            List<String> clipped = new ArrayList<>();
            for (String document : documents) {
                String text = document == null ? "" : document;
                clipped.add(text.length() > 1500 ? text.substring(0, 1500) : text);
            }
            Map<String, Object> payload = new HashMap<>();
            payload.put("model", model);
            payload.put("query", query);
            payload.put("documents", clipped);
            payload.put("top_n", Math.max(1, Math.min(topN, documents.size())));
            String base = properties.getSiliconflow().getBaseUrl();
            if (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            String body = postRerank(base, payload);
            if (body == null) {
                return null;
            }
            JsonNode results = objectMapper.readTree(body).path("results");
            if (!results.isArray() || results.isEmpty()) {
                results = objectMapper.readTree(body).path("data");
            }
            List<ScoredIndex> scored = new ArrayList<>();
            for (JsonNode item : results) {
                int index = item.path("index").asInt(-1);
                double score = item.path("relevance_score").asDouble(item.path("score").asDouble(0));
                if (index >= 0 && index < documents.size()) {
                    scored.add(new ScoredIndex(index, score));
                }
            }
            scored.sort(Comparator.comparingDouble(ScoredIndex::score).reversed());
            if (scored.isEmpty()) {
                log.warn("rerank returned no usable items, body={}", body.length() > 200 ? body.substring(0, 200) : body);
            }
            return scored;
        } catch (Exception e) {
            log.warn("rerank failed, keep RRF order: {}", e.getMessage());
            return null;
        }
    }

    private String postRerank(String base, Map<String, Object> payload) throws Exception {
        long start = System.currentTimeMillis();
        try {
            return callRerank(base, payload);
        } catch (Exception first) {
            long elapsed = System.currentTimeMillis() - start;
            if (elapsed > 1500 || !networkError(first)) {
                throw first;
            }
            log.warn("Network reset detected, retrying rerank (attempt 2/2, cause={}, elapsed={}ms)",
                    rootMessage(first), elapsed);
            Thread.sleep(200 + ThreadLocalRandom.current().nextInt(100));
            return callRerank(base, payload);
        }
    }

    private String callRerank(String base, Map<String, Object> payload) {
        return llmWebClient.post()
                .uri(base + "/v1/rerank")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.rerankKey())
                .bodyValue(payload)
                .retrieve()
                .bodyToMono(String.class)
                .block(Duration.ofMillis(2500));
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

    public record ScoredIndex(int index, double score) {}
}
