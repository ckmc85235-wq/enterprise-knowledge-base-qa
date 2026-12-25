package com.kb.module.rag.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.config.LlmProperties;
import com.kb.security.SecretResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Slf4j
@Service
@RequiredArgsConstructor
public class LlmClient {

    private final WebClient llmWebClient;
    private final LlmProperties properties;
    private final ObjectMapper objectMapper;
    private final SecretResolver secretResolver;

    public boolean available() {
        return secretResolver.chatKey() != null;
    }

    public String complete(String model, List<Map<String, String>> messages) {
        return complete(model, messages, Duration.ofSeconds(40));
    }

    /** timeout 到点直接抛错返回 null，用于 Self-RAG 这类不允许拖慢主链路的短调用 */
    public String complete(String model, List<Map<String, String>> messages, Duration timeout, int maxTokens,
                           double temperature) {
        return complete(model, messages, timeout, maxTokens, temperature, 0.9);
    }

    public String complete(String model, List<Map<String, String>> messages, Duration timeout, int maxTokens,
                           double temperature, double topP) {
        if (!available()) {
            return null;
        }
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("model", model == null || model.isBlank() ? properties.getDeepseek().getModel() : model);
            payload.put("stream", false);
            payload.put("messages", messages);
            payload.put("temperature", temperature);
            payload.put("top_p", topP);
            payload.put("max_tokens", maxTokens);
            String body = llmWebClient.post()
                    .uri(endpoint())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.chatKey())
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(timeout);
            if (body == null) {
                return null;
            }
            return objectMapper.readTree(body).path("choices").path(0).path("message").path("content").asText(null);
        } catch (Exception e) {
            com.kb.common.util.Metrics.llmError();
            log.warn("llm complete failed: {}", e.getMessage());
            return null;
        }
    }

    public String complete(String model, List<Map<String, String>> messages, Duration timeout, int maxTokens) {
        if (!available()) {
            return null;
        }
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("model", model == null || model.isBlank() ? properties.getDeepseek().getModel() : model);
            payload.put("stream", false);
            payload.put("messages", messages);
            payload.put("temperature", 0);
            payload.put("top_p", 0.9);
            payload.put("max_tokens", maxTokens);
            String body = llmWebClient.post()
                    .uri(endpoint())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.chatKey())
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(timeout);
            if (body == null) {
                return null;
            }
            return objectMapper.readTree(body).path("choices").path(0).path("message").path("content").asText(null);
        } catch (Exception e) {
            log.warn("llm complete failed: {}", e.getMessage());
            return null;
        }
    }

    public String complete(String model, List<Map<String, String>> messages, Duration timeout) {
        if (!available()) {
            return null;
        }
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("model", model == null || model.isBlank() ? properties.getDeepseek().getModel() : model);
            payload.put("stream", false);
            payload.put("messages", messages);
            payload.put("temperature", 0.7);
            payload.put("top_p", 0.9);
            payload.put("frequency_penalty", 0.3);
            payload.put("presence_penalty", 0.3);
            String body = llmWebClient.post()
                    .uri(endpoint())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.chatKey())
                    .bodyValue(payload)
                    .retrieve()
                    .bodyToMono(String.class)
                    .block(timeout);
            if (body == null) {
                return null;
            }
            return objectMapper.readTree(body).path("choices").path(0).path("message").path("content").asText(null);
        } catch (Exception e) {
            log.warn("llm complete failed: {}", e.getMessage());
            return null;
        }
    }

    public record JudgeCompletion(String content, long promptTokens, long completionTokens) {}

    public JudgeCompletion judgeComplete(String model, List<Map<String, Object>> messages) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model);
        payload.put("stream", false);
        payload.put("messages", messages);
        payload.put("temperature", 0);
        payload.put("top_p", 0.9);
        payload.put("max_tokens", 1024);
        String base = properties.getSiliconflow().getBaseUrl();
        if (base != null && base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String body = llmWebClient.post()
                .uri(base + "/v1/chat/completions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.embeddingKey())
                .bodyValue(payload)
                .retrieve()
                .bodyToMono(String.class)
                .block(Duration.ofSeconds(120));
        JsonNode root = objectMapper.readTree(body);
        String content = root.path("choices").path(0).path("message").path("content").asText("");
        JsonNode usage = root.path("usage");
        return new JudgeCompletion(content,
                usage.path("prompt_tokens").asLong(0),
                usage.path("completion_tokens").asLong(0));
    }

    public void stream(String model, List<Map<String, String>> messages, Consumer<String> onDelta, BooleanSupplier cancelled) {
        stream(model, messages, onDelta, cancelled, 900);
    }

    /** maxTokens 用于短问句压缩篇幅：问一句话不该生成八百字 */
    public void stream(String model, List<Map<String, String>> messages, Consumer<String> onDelta,
                       BooleanSupplier cancelled, int maxTokens) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("model", model == null || model.isBlank() ? properties.getDeepseek().getModel() : model);
        payload.put("stream", true);
        payload.put("messages", messages);
        payload.put("temperature", 0.65);
        payload.put("top_p", 0.9);
        payload.put("max_tokens", maxTokens);
        payload.put("frequency_penalty", 0.35);
        payload.put("presence_penalty", 0.35);
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        llmWebClient.post()
                .uri(endpoint())
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.chatKey())
                .bodyValue(payload)
                .retrieve()
                .bodyToFlux(DataBuffer.class)
                .timeout(Duration.ofSeconds(120))
                .takeWhile(buf -> cancelled == null || !cancelled.getAsBoolean())
                .doOnNext(buf -> {
                    try {
                        int n = buf.readableByteCount();
                        if (n > 0) {
                            byte[] bytes = new byte[n];
                            buf.read(bytes);
                            pending.write(bytes);
                        }
                        drain(pending, onDelta, false);
                    } catch (Exception e) {
                        log.warn("sse decode failed: {}", e.getMessage());
                    } finally {
                        DataBufferUtils.release(buf);
                    }
                })
                .blockLast(Duration.ofSeconds(130));
        try {
            drain(pending, onDelta, true);
        } catch (Exception e) {
            log.warn("sse decode failed: {}", e.getMessage());
        }
    }

    private void drain(ByteArrayOutputStream pending, Consumer<String> onDelta, boolean flush) throws Exception {
        byte[] all = pending.toByteArray();
        if (all.length == 0) {
            return;
        }
        int end = all.length;
        if (!flush) {
            end = -1;
            for (int i = all.length - 1; i >= 0; i--) {
                if (all[i] == '\n') {
                    end = i + 1;
                    break;
                }
            }
            if (end < 0) {
                return;
            }
        }
        String text = new String(all, 0, end, StandardCharsets.UTF_8);
        pending.reset();
        if (end < all.length) {
            pending.write(all, end, all.length - end);
        }
        int from = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                emit(text.substring(from, i).trim(), onDelta);
                from = i + 1;
            }
        }
        if (flush && from < text.length()) {
            emit(text.substring(from).trim(), onDelta);
        }
    }

    private void emit(String line, Consumer<String> onDelta) {
        if (line.isEmpty() || line.startsWith(":") || !line.startsWith("data:")) {
            return;
        }
        String data = line.substring(5).trim();
        if (data.isEmpty() || "[DONE]".equals(data)) {
            return;
        }
        try {
            JsonNode node = objectMapper.readTree(data);
            String content = node.path("choices").path(0).path("delta").path("content").asText("");
            if (!content.isEmpty()) {
                onDelta.accept(content);
            }
        } catch (Exception ignored) {
            // 半包或心跳，忽略
        }
    }

    private String endpoint() {
        String base = properties.getDeepseek().getBaseUrl();
        if (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/chat/completions";
    }
}
