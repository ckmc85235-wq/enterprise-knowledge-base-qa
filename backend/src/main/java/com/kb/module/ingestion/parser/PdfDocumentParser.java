package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@lombok.extern.slf4j.Slf4j
public class PdfDocumentParser implements DocumentParser {

    private static final int MAX_PAGES = 500;

    @Override
    public boolean supports(String ext) {
        return ".pdf".equals(ext);
    }

    @Override
    public List<ChunkModels.ChunkSource> parse(byte[] content, String fileName) throws Exception {
        List<ChunkModels.ChunkSource> blocks = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(content)) {
            PDFTextStripper stripper = new PDFTextStripper();
            int pages = document.getNumberOfPages();
            if (pages > MAX_PAGES) {
                log.warn("PDF 页数 {} 超过上限 {}，拒绝解析", pages, MAX_PAGES);
                throw new RuntimeException("PDF 页数超过最大限制 " + MAX_PAGES + " 页（实际 " + pages + " 页）");
            }
            for (int page = 1; page <= pages; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = normalize(stripper.getText(document));
                if (text.isBlank()) {
                    continue;
                }
                blocks.add(new ChunkModels.ChunkSource(text, page, firstHeading(text)));
            }
        }
        return blocks;
    }

    static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    static String firstHeading(String text) {
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("#") || t.matches("^第[0-9一二三四五六七八九十百]+[章节篇].*")) {
                return t.replaceFirst("^#{1,6}\\s+", "");
            }
            if (t.length() >= 2 && t.length() <= 40 && !t.endsWith("。") && !t.endsWith(".")) {
                return t;
            }
        }
        return null;
    }
}
