package com.kb.module.rag.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.kb.config.LlmProperties;
import com.kb.security.SecretResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class VisionClient {

    private final WebClient llmWebClient;
    private final LlmProperties properties;
    private final SecretResolver secretResolver;
    private final ObjectMapper objectMapper;

    @Value("${llm.siliconflow.vision-model:Qwen/Qwen3-VL-8B-Instruct}")
    private String visionModel;

    private static final String OCR_PROMPT =
            "你是 OCR 引擎。逐字提取图片中的所有文字，保持原有段落与标题结构，只输出提取到的文字内容，"
                    + "不要输出任何解释、页码、序号标记或与图片无关的内容。若图片中没有文字，只输出空内容。"
                    + "输出必须使用简体中文。";

    public String ocrPage(String imageDataUrl) {
        if (!available()) {
            throw new IllegalStateException("siliconflow key not configured");
        }
        List<Map<String, Object>> content = List.of(
                Map.of("type", "text", "text", OCR_PROMPT),
                Map.of("type", "image_url", "image_url", Map.of("url", imageDataUrl)));
        Map<String, Object> payload = Map.of(
                "model", visionModel,
                "messages", List.of(Map.of("role", "user", "content", content)),
                "max_tokens", 4096,
                "temperature", 0);
        String base = properties.getSiliconflow().getBaseUrl();
        if (base != null && base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        Exception last = null;
        for (int attempt = 0; attempt <= 3; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(1000L * (1L << attempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", ie);
                }
            }
            try {
                String body = llmWebClient.post()
                        .uri(base + "/v1/chat/completions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + secretResolver.embeddingKey())
                        .bodyValue(payload)
                        .retrieve()
                        .bodyToMono(String.class)
                        .block(Duration.ofSeconds(120));
                if (body == null) {
                    throw new IllegalStateException("empty response");
                }
                JsonNode root = objectMapper.readTree(body);
                JsonNode text = root.path("choices").path(0).path("message").path("content");
                if (text.isMissingNode() || text.asText("").isBlank()) {
                    throw new IllegalStateException("no content in response");
                }
                return text.asText();
            } catch (Exception e) {
                last = e;
                log.warn("vision OCR attempt {}/4 failed: {}", attempt + 1, e.getMessage());
                if (!retryable(e)) {
                    break;
                }
            }
        }
        throw new IllegalStateException(last == null ? "OCR failed" : last.getMessage());
    }

    private boolean retryable(Throwable e) {
        Throwable t = e;
        while (t != null) {
            if (t instanceof org.springframework.web.reactive.function.client.WebClientResponseException wce) {
                return wce.getStatusCode().is5xxServerError();
            }
            t = t.getCause();
        }
        return true;
    }

    public boolean available() {
        return secretResolver.embeddingKey() != null;
    }
}
