package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;

import java.util.List;

public interface DocumentParser {

    boolean supports(String ext);

    List<ChunkModels.ChunkSource> parse(byte[] content, String fileName) throws Exception;
}
