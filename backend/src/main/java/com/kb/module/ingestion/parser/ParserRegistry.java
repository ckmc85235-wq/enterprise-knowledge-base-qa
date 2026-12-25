package com.kb.module.ingestion.parser;

import com.kb.common.api.ErrorCode;
import com.kb.common.exception.BusinessException;
import com.kb.common.util.ChunkModels;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ParserRegistry {

    private final List<DocumentParser> parsers;

    public List<ChunkModels.ChunkSource> parse(String ext, byte[] content, String fileName) {
        String normalized = ext == null ? "" : ext.toLowerCase();
        if (!normalized.startsWith(".") && !normalized.isEmpty()) {
            normalized = "." + normalized;
        }
        for (DocumentParser parser : parsers) {
            if (parser.supports(normalized)) {
                try {
                    // 治本：目录页在进入分块前剔除（标题碎片不再入库，同时消除目录页造成的重复分块）
                    return TocPageFilter.filterTocPages(parser.parse(content, fileName));
                } catch (BusinessException e) {
                    throw e;
                } catch (Exception e) {
                    throw new BusinessException(ErrorCode.DOC_PARSE_FAILED, e.getMessage());
                }
            }
        }
        throw new BusinessException(ErrorCode.FILE_TYPE_NOT_ALLOWED, "unsupported type: " + normalized);
    }
}
