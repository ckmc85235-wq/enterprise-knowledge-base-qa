package com.kb.security;

import com.kb.config.LlmProperties;
import com.kb.module.admin.entity.ModelConfig;
import com.kb.module.admin.service.ModelConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SecretResolver {

    private final ModelConfigService modelConfigService;
    private final SecretCipher cipher;
    private final LlmProperties properties;

    public String chatKey() {
        ModelConfig config = modelConfigService.current();
        return first(decrypt(config.getChatApiKeyCipher()), properties.getDeepseek().getApiKey());
    }

    public String embeddingKey() {
        ModelConfig config = modelConfigService.current();
        return first(decrypt(config.getEmbeddingApiKeyCipher()), properties.getSiliconflow().getApiKey());
    }

    public String rerankKey() {
        ModelConfig config = modelConfigService.current();
        return first(decrypt(config.getRerankApiKeyCipher()), properties.getSiliconflow().getApiKey());
    }

    private String decrypt(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        try {
            return cipher.decrypt(stored);
        } catch (Exception e) {
            return null;
        }
    }

    private String first(String db, String env) {
        if (db != null && !db.isBlank()) {
            return db;
        }
        if (env != null && !env.isBlank()) {
            return env;
        }
        return null;
    }
}
