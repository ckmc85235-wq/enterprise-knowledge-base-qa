package com.kb.module.admin.service;

import com.kb.common.exception.BusinessException;
import com.kb.config.LlmProperties;
import com.kb.module.admin.entity.ModelConfig;
import com.kb.module.admin.mapper.ModelConfigMapper;
import com.kb.security.SecretCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class ModelConfigService {

    private static final long CACHE_TTL_MS = 60_000L;

    private final ModelConfigMapper modelConfigMapper;
    private final SecretCipher secretCipher;
    private final LlmProperties properties;

    private volatile ModelConfig cache;
    private volatile long cacheAt;

    public ModelConfig current() {
        ModelConfig cached = cache;
        if (cached != null && System.currentTimeMillis() - cacheAt < CACHE_TTL_MS) {
            return cached;
        }
        synchronized (this) {
            if (cache != null && System.currentTimeMillis() - cacheAt < CACHE_TTL_MS) {
                return cache;
            }
            ModelConfig config = modelConfigMapper.selectById(1L);
            ModelConfig result = config != null ? config : defaults();
            cache = result;
            cacheAt = System.currentTimeMillis();
            return result;
        }
    }

    public ModelConfig view() {
        ModelConfig config = modelConfigMapper.selectById(1L);
        if (config == null) {
            config = defaults();
        }
        config.setChatApiKey(display(config.getChatApiKeyCipher(), properties.getDeepseek().getApiKey()));
        config.setEmbeddingApiKey(display(config.getEmbeddingApiKeyCipher(), properties.getSiliconflow().getApiKey()));
        config.setRerankApiKey(display(config.getRerankApiKeyCipher(), properties.getSiliconflow().getApiKey()));
        config.setChatApiKeyCipher(null);
        config.setEmbeddingApiKeyCipher(null);
        config.setRerankApiKeyCipher(null);
        return config;
    }

    public ModelConfig update(ModelConfig incoming) {
        if (incoming.getChunkSize() == null || incoming.getChunkSize() < 80 || incoming.getChunkSize() > 2000) {
            throw new BusinessException("chunkSize 需在 80~2000");
        }
        int overlap = incoming.getChunkOverlap() == null ? 0 : incoming.getChunkOverlap();
        if (overlap < 0 || overlap >= incoming.getChunkSize() / 2) {
            throw new BusinessException("chunkOverlap 需小于 chunkSize 的一半");
        }
        ModelConfig config = current();
        config.setId(1L);
        config.setChatModel(blank(incoming.getChatModel(), config.getChatModel()));
        config.setEmbeddingModel(blank(incoming.getEmbeddingModel(), config.getEmbeddingModel()));
        config.setRerankModel(blank(incoming.getRerankModel(), config.getRerankModel()));
        config.setChunkSize(incoming.getChunkSize());
        config.setChunkOverlap(overlap);
        config.setRetrieveTopK(bound(incoming.getRetrieveTopK(), 5, 50, 20));
        config.setRrfK(bound(incoming.getRrfK(), 1, 200, 60));
        config.setRerankTopN(bound(incoming.getRerankTopN(), 1, 20, 10));
        config.setPromptTopN(bound(incoming.getPromptTopN(), 1, 10, 5));
        config.setEnableRerank(flag(incoming.getEnableRerank(), 1));
        config.setEnableRewrite(flag(incoming.getEnableRewrite(), 1));
        config.setRateLimitPerMin(bound(incoming.getRateLimitPerMin(), 1, 300, 30));
        applySecret(incoming.getChatApiKey(), config::setChatApiKeyCipher);
        applySecret(incoming.getEmbeddingApiKey(), config::setEmbeddingApiKeyCipher);
        applySecret(incoming.getRerankApiKey(), config::setRerankApiKeyCipher);
        config.setUpdateTime(LocalDateTime.now());
        if (modelConfigMapper.selectById(1L) == null) {
            modelConfigMapper.insert(config);
        } else {
            modelConfigMapper.updateById(config);
        }
        cache = null;
        return view();
    }

    private ModelConfig defaults() {
        ModelConfig config = new ModelConfig();
        config.setId(1L);
        config.setChatModel("deepseek-chat");
        config.setEmbeddingModel("BAAI/bge-m3");
        config.setRerankModel("BAAI/bge-reranker-v2-m3");
        config.setChunkSize(500);
        config.setChunkOverlap(80);
        config.setRetrieveTopK(20);
        config.setRrfK(60);
        config.setRerankTopN(10);
        config.setPromptTopN(5);
        config.setEnableRerank(1);
        config.setEnableRewrite(1);
        config.setRateLimitPerMin(30);
        return config;
    }

    private void applySecret(String incoming, java.util.function.Consumer<String> setter) {
        if (incoming == null || incoming.isBlank() || incoming.contains("****")) {
            return;
        }
        setter.accept(secretCipher.encrypt(incoming.trim()));
    }

    private String display(String stored, String env) {
        String plain = null;
        if (stored != null && !stored.isBlank()) {
            try {
                plain = secretCipher.decrypt(stored);
            } catch (Exception ignored) {
                plain = null;
            }
        }
        if (plain == null || plain.isBlank()) {
            plain = env;
        }
        if (plain == null || plain.isBlank()) {
            return null;
        }
        return SecretCipher.mask(plain);
    }

    private String blank(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim();
    }

    private int bound(Integer value, int min, int max, int fallback) {
        if (value == null) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }

    private int flag(Integer value, int fallback) {
        if (value == null) {
            return fallback;
        }
        return value == 0 ? 0 : 1;
    }
}
