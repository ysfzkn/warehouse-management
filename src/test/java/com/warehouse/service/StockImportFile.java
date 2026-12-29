package com.warehouse.service;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Testlerin stok yükleme dosyası: sayılar sayı hücresi, gerisi metin hücresi olur. */
final class StockImportFile {

    private StockImportFile() {
    }

    /** Zorunlu sütunlar: ürün adı, stok kodu, kategori, miktar. */
    static Object[] row(String sku, Object quantity) {
        return new Object[] {"Ürün " + sku, sku, "Sipariş Önerisi", quantity};
    }

    static MockMultipartFile of(Object[]... rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("Ürün Adı");
            for (int i = 0; i < rows.length; i++) {
                Row line = sheet.createRow(i + 1);
                for (int column = 0; column < rows[i].length; column++) {
                    if (rows[i][column] instanceof Number number) {
                        line.createCell(column).setCellValue(number.doubleValue());
                    } else if (rows[i][column] != null) {
                        line.createCell(column).setCellValue(rows[i][column].toString());
                    }
                }
            }
            workbook.write(out);
            return new MockMultipartFile("file", "stok.xlsx", null, out.toByteArray());
        }
    }
}
