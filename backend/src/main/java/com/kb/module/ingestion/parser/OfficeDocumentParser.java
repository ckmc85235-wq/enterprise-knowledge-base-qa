package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

@Component
public class OfficeDocumentParser implements DocumentParser {

    static {
        // 防御 OOXML 压缩炸弹：压缩比低于 1% 或单条目超过 50MB 时由 POI 直接抛异常
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxEntrySize(50L * 1024 * 1024);
    }

    @Override
    public boolean supports(String ext) {
        return ".xlsx".equals(ext) || ".xls".equals(ext) || ".pptx".equals(ext) || ".ppt".equals(ext);
    }

    @Override
    public List<ChunkModels.ChunkSource> parse(byte[] content, String fileName) throws Exception {
        String ext = extension(fileName);
        if (".pptx".equals(ext)) {
            return parsePptx(content);
        }

        if (".xlsx".equals(ext)) {
            return parseXlsx(content);
        }
        throw new IllegalArgumentException("暂不解析旧版 " + ext + "，请另存为 xlsx/pptx");
    }

    private List<ChunkModels.ChunkSource> parsePptx(byte[] content) throws Exception {
        List<ChunkModels.ChunkSource> blocks = new ArrayList<>();
        try (XMLSlideShow show = new XMLSlideShow(new ByteArrayInputStream(content))) {
            int page = 1;
            for (XSLFSlide slide : show.getSlides()) {
                StringBuilder buf = new StringBuilder();
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape) {
                        String text = textShape.getText();
                        if (text != null && !text.isBlank()) {
                            buf.append(text.trim()).append('\n');
                        }
                    }
                }
                String text = buf.toString().trim();
                if (!text.isBlank()) {
                    blocks.add(new ChunkModels.ChunkSource(text, page, "第" + page + "页"));
                }
                page++;
            }
        }
        return blocks;
    }

    private List<ChunkModels.ChunkSource> parseXlsx(byte[] content) throws Exception {
        List<ChunkModels.ChunkSource> blocks = new ArrayList<>();
        DataFormatter formatter = new DataFormatter();
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                Sheet sheet = workbook.getSheetAt(i);
                StringBuilder buf = new StringBuilder();
                for (Row row : sheet) {
                    List<String> cells = new ArrayList<>();
                    for (Cell cell : row) {
                        String value = formatter.formatCellValue(cell);
                        if (value != null && !value.isBlank()) {
                            cells.add(value.trim());
                        }
                    }
                    if (!cells.isEmpty()) {
                        buf.append(String.join(" | ", cells)).append('\n');
                    }
                }
                String text = buf.toString().trim();
                if (!text.isBlank()) {
                    blocks.add(new ChunkModels.ChunkSource(text, i + 1, sheet.getSheetName()));
                }
            }
        }
        return blocks;
    }

    private String extension(String fileName) {
        if (fileName == null) {
            return "";
        }
        int idx = fileName.lastIndexOf('.');
        return idx < 0 ? "" : fileName.substring(idx).toLowerCase();
    }
}
