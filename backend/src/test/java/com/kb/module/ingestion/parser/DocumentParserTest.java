package com.kb.module.ingestion.parser;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DocumentParserTest {

    @Test
    void parsesPdfWithPageNumber() throws Exception {
        byte[] pdf;
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText("Knowledge base policy page");
                stream.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            pdf = out.toByteArray();
        }
        var blocks = new PdfDocumentParser().parse(pdf, "policy.pdf");
        assertFalse(blocks.isEmpty());
        assertTrue(blocks.get(0).text().contains("Knowledge"));
        assertTrue(blocks.get(0).pageNo() == 1);
    }

    @Test
    void parsesMarkdownHeadings() {
        byte[] md = "# 标题\n正文内容\n## 第二节\n更多内容".getBytes(StandardCharsets.UTF_8);
        var blocks = new TextDocumentParser().parse(md, "readme.md");
        assertTrue(blocks.size() >= 2);
        assertTrue(blocks.stream().anyMatch(b -> "第二节".equals(b.heading())));
    }

    @Test
    void parsesDocxParagraph() throws Exception {
        byte[] bytes;
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFParagraph paragraph = document.createParagraph();
            paragraph.createRun().setText("报销需要发票");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            bytes = out.toByteArray();
        }
        var blocks = new WordDocumentParser().parse(bytes, "rule.docx");
        assertFalse(blocks.isEmpty());
        assertTrue(blocks.get(0).text().contains("发票"));
    }
}
