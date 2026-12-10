package com.bitledger.service.impl;

import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * WeChat Excel 原生日期序列解析回归：真实样本为 NUMBER + LocalDateTime，
 * 不得再经过 JVM 默认时区产生 +8h。
 */
class BillBatchParserDateTest {

    @Test
    void parsesExcelSerialAsNaiveLocalTimeInBothDefaultZones() throws Exception {
        TimeZone original = TimeZone.getDefault();
        try {
            assertParsedInZone(TimeZone.getTimeZone("UTC"));
            assertParsedInZone(TimeZone.getTimeZone("Asia/Shanghai"));
        } finally {
            TimeZone.setDefault(original);
        }
    }

    private void assertParsedInZone(TimeZone zone) throws Exception {
        TimeZone.setDefault(zone);
        BillBatchParser.Result result = BillBatchParser.parse(workbook(), "微信-本人主账号");
        assertEquals(3, result.getRows().size());
        assertRow(result.getRows().get(0), LocalDateTime.of(2026, 11, 1, 16, 25, 39));
        assertRow(result.getRows().get(1), LocalDateTime.of(2026, 10, 31, 20, 26, 37));
        assertRow(result.getRows().get(2), LocalDateTime.of(2026, 10, 29, 9, 21, 2));
    }

    private void assertRow(BillBatchParser.Row row, LocalDateTime expected) {
        assertEquals(expected, row.occurredAt);
        assertEquals(1, row.direction);
    }

    private byte[] workbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Sheet1");
            String[] headers = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态", "交易单号", "商户单号", "备注"};
            var header = sheet.createRow(17);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            double[] serials = {46327.6844791667, 46326.8518171296, 46324.3896064815};
            String[] ids = {"WX-SERIAL-1", "WX-SERIAL-2", "WX-SERIAL-3"};
            for (int i = 0; i < serials.length; i++) {
                var row = sheet.createRow(18 + i);
                var date = row.createCell(0);
                date.setCellValue(serials[i]);
                date.setCellStyle(dateStyle);
                row.createCell(1).setCellValue("商户消费");
                row.createCell(2).setCellValue("商户");
                row.createCell(3).setCellValue("商品");
                row.createCell(4).setCellValue("支出");
                row.createCell(5).setCellValue(1.00);
                row.createCell(6).setCellValue("零钱通");
                row.createCell(7).setCellValue("支付成功");
                row.createCell(8).setCellValue(ids[i]);
                row.createCell(9).setCellValue("M" + i);
                row.createCell(10).setCellValue("");
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
