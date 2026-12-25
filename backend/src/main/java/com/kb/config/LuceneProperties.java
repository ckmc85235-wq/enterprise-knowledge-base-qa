package com.kb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "lucene")
public class LuceneProperties {

    private String indexDir = "../data/lucene";

    private int embeddingDim = 1024;
}
