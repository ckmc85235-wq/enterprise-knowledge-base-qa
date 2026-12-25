package com.kb.module.ingestion.parser;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OfficeParserBombTest {

    @Test
    void rejectsZipBombXlsx() throws Exception {
        byte[] bomb = buildBombXlsx();
        System.out.println("bomb size compressed = " + bomb.length + " bytes, uncompressed ~50MB");

        OfficeDocumentParser parser = new OfficeDocumentParser();
        Exception ex = assertThrows(Exception.class, () -> parser.parse(bomb, "bomb.xlsx"));
        String msg = String.valueOf(ex.getMessage());
        System.out.println("thrown: " + ex.getClass().getName() + " -> " + msg);
        assertTrue(ex instanceof java.io.IOException || ex instanceof RuntimeException,
                "expected POI zip-bomb rejection, got " + ex.getClass());
    }

    private byte[] buildBombXlsx() throws Exception {
        org.apache.poi.xssf.usermodel.XSSFWorkbook wb = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
        wb.createSheet("s").createRow(0).createCell(0).setCellValue("x");
        ByteArrayOutputStream base = new ByteArrayOutputStream();
        wb.write(base);
        wb.close();

        byte[] padding = new byte[50 * 1024 * 1024];
        Arrays.fill(padding, (byte) ' ');

        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(base.toByteArray()));
             ZipOutputStream zos = new ZipOutputStream(result)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                zis.transferTo(buf);
                zos.putNextEntry(new ZipEntry(entry.getName()));
                if ("xl/worksheets/sheet1.xml".equals(entry.getName())) {
                    String xml = buf.toString(StandardCharsets.UTF_8);
                    int idx = xml.lastIndexOf("</worksheet>");
                    zos.write(xml.substring(0, idx).getBytes(StandardCharsets.UTF_8));
                    zos.write(padding);
                    zos.write(xml.substring(idx).getBytes(StandardCharsets.UTF_8));
                } else {
                    zos.write(buf.toByteArray());
                }
                zos.closeEntry();
            }
        }
        return result.toByteArray();
    }
}
