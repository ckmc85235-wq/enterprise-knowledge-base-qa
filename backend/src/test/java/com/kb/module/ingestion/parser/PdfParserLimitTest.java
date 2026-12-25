package com.kb.module.ingestion.parser;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfParserLimitTest {

    @Test
    void rejectsPdfOverPageLimit() throws Exception {
        byte[] pdf;
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < 501; i++) {
                doc.addPage(new PDPage());
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            pdf = out.toByteArray();
        }
        System.out.println("generated pdf bytes = " + pdf.length + ", pages = 501");

        PdfDocumentParser parser = new PdfDocumentParser();
        RuntimeException ex = assertThrows(RuntimeException.class, () -> parser.parse(pdf, "big.pdf"));
        System.out.println("thrown: " + ex.getMessage());
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("超过最大限制"),
                "unexpected message: " + ex.getMessage());
    }
}
