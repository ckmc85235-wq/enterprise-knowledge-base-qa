package com.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    private Deepseek deepseek = new Deepseek();
    private Siliconflow siliconflow = new Siliconflow();

    @Data
    public static class Deepseek {
        private String baseUrl = "https://api.deepseek.com";
        private String apiKey = "";
        private String model = "deepseek-chat";
    }

    @Data
    public static class Siliconflow {
        private String baseUrl = "https://api.siliconflow.cn";
        private String apiKey = "";
        private String embeddingModel = "BAAI/bge-m3";
        private String rerankModel = "BAAI/bge-reranker-v2-m3";
    }

    public boolean hasChatKey() {
        return deepseek.getApiKey() != null && !deepseek.getApiKey().isBlank();
    }

    public boolean hasEmbeddingKey() {
        return siliconflow.getApiKey() != null && !siliconflow.getApiKey().isBlank();
    }
}
