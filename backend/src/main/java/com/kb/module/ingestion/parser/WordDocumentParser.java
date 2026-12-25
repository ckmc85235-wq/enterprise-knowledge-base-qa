package com.kb.module.ingestion.parser;

import com.kb.common.util.ChunkModels;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

@Component
public class WordDocumentParser implements DocumentParser {

    static {
        // .docx 同样是 OOXML 压缩包，这里单独兜一道，避免只加载 Word 解析器时失去防护
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxEntrySize(50L * 1024 * 1024);
    }

    @Override
    public boolean supports(String ext) {
        return ".docx".equals(ext) || ".doc".equals(ext);
    }

    @Override
    public List<ChunkModels.ChunkSource> parse(byte[] content, String fileName) throws Exception {
        if (fileName != null && fileName.toLowerCase().endsWith(".doc")) {
            return parseDoc(content);
        }
        return parseDocx(content);
    }

    private List<ChunkModels.ChunkSource> parseDoc(byte[] content) throws Exception {
        try (HWPFDocument doc = new HWPFDocument(new ByteArrayInputStream(content));
             WordExtractor extractor = new WordExtractor(doc)) {
            String text = PdfDocumentParser.normalize(extractor.getText());
            if (text.isBlank()) {
                return List.of();
            }
            return List.of(new ChunkModels.ChunkSource(text, null, PdfDocumentParser.firstHeading(text)));
        }
    }

    private List<ChunkModels.ChunkSource> parseDocx(byte[] content) throws Exception {
        List<ChunkModels.ChunkSource> blocks = new ArrayList<>();
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(content))) {
            String heading = null;
            StringBuilder buf = new StringBuilder();
            for (IBodyElement element : doc.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = paragraph.getText();
                    if (text == null || text.isBlank()) {
                        continue;
                    }
                    if (isHeading(paragraph)) {
                        flush(blocks, heading, buf);
                        heading = text.trim();
                        buf.append(text.trim()).append('\n');
                    } else {
                        buf.append(text.trim()).append('\n');
                    }
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        List<String> cells = new ArrayList<>();
                        for (XWPFTableCell cell : row.getTableCells()) {
                            String cellText = cell.getText();
                            if (cellText != null && !cellText.isBlank()) {
                                cells.add(cellText.trim());
                            }
                        }
                        if (!cells.isEmpty()) {
                            buf.append(String.join(" | ", cells)).append('\n');
                        }
                    }
                }
            }
            flush(blocks, heading, buf);
        }
        return blocks;
    }

    private boolean isHeading(XWPFParagraph paragraph) {
        String style = paragraph.getStyle();
        if (style != null && style.toLowerCase().contains("heading")) {
            return true;
        }
        return paragraph.getCTP() != null
                && paragraph.getCTP().getPPr() != null
                && paragraph.getCTP().getPPr().getOutlineLvl() != null;
    }

    private void flush(List<ChunkModels.ChunkSource> blocks, String heading, StringBuilder buf) {
        String text = buf.toString().trim();
        buf.setLength(0);
        if (!text.isBlank()) {
            blocks.add(new ChunkModels.ChunkSource(text, null, heading));
        }
    }
}
