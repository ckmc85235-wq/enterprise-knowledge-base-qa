package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Component
@lombok.extern.slf4j.Slf4j
public class TextDocumentParser implements DocumentParser {

    private static final int MAX_CHARS = 1_000_000;

    @Override
    public boolean supports(String ext) {
        return ".txt".equals(ext) || ".md".equals(ext) || ".csv".equals(ext);
    }

    @Override
    public List<ChunkModels.ChunkSource> parse(byte[] content, String fileName) {
        String text = new String(content, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        if (text.length() > MAX_CHARS) {
            log.warn("文本过长（{} 字符），已截断至 {} 字", text.length(), MAX_CHARS);
            text = text.substring(0, MAX_CHARS);
        }
        text = PdfDocumentParser.normalize(text);
        if (text.isBlank()) {
            return List.of();
        }
        boolean markdown = fileName != null && fileName.toLowerCase().endsWith(".md");
        if (!markdown) {
            return List.of(new ChunkModels.ChunkSource(text, null, PdfDocumentParser.firstHeading(text)));
        }
        return splitMarkdown(text);
    }

    private List<ChunkModels.ChunkSource> splitMarkdown(String text) {
        List<ChunkModels.ChunkSource> blocks = new ArrayList<>();
        String heading = null;
        StringBuilder buf = new StringBuilder();
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("#")) {
                flush(blocks, heading, buf);
                heading = trimmed.replaceFirst("^#{1,6}\\s+", "");
            }
            buf.append(line).append('\n');
        }
        flush(blocks, heading, buf);
        return blocks;
    }

    private void flush(List<ChunkModels.ChunkSource> blocks, String heading, StringBuilder buf) {
        String text = buf.toString().trim();
        buf.setLength(0);
        if (!text.isBlank()) {
            blocks.add(new ChunkModels.ChunkSource(text, null, heading));
        }
    }
}
