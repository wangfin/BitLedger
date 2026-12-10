package com.bitledger.service.impl;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 浦发文本型/扫描型 PDF 合成样例：只验证本地解析边界，不接触真实账单。
 */
class BillBatchPdfParserTest {

    private static final String FONT = "C:/Windows/Fonts/simhei.ttf";

    @Test
    void parsesPufaTextPdfIntoPendingMappableRows() throws Exception {
        byte[] pdf = textPdf();
        BillBatchParser.Result result = BillBatchParser.parse(pdf, "浦发-工资卡");
        assertEquals(BillBatchParser.TYPE_BANK_PDF, result.getSourceType());
        List<BillBatchParser.Row> rows = result.getRows();
        assertEquals(6, rows.size());

        assertEquals("NEEDS_MAPPING", rows.get(0).reasonCode);
        assertEquals(0, new java.math.BigDecimal("17.10").compareTo(rows.get(0).amount));
        assertEquals(1, rows.get(0).direction);
        assertEquals("NEEDS_MAPPING", rows.get(1).reasonCode);
        assertEquals(0, new java.math.BigDecimal("188.50").compareTo(rows.get(1).amount));
        assertEquals("NEEDS_MAPPING", rows.get(2).reasonCode);
        assertEquals(0, new java.math.BigDecimal("100.00").compareTo(rows.get(2).amount));

        assertEquals("SPECIAL_TYPE", rows.get(3).reasonCode);
        assertEquals("SPECIAL_TYPE", rows.get(4).reasonCode);
        assertEquals(2, rows.get(5).status);
        assertEquals("STATUS_CLOSED", rows.get(5).reasonCode);
    }

    @Test
    void bankSourceHashKeepsLegacyAliasDomain() throws Exception {
        byte[] pdf = textPdf();
        BillBatchParser.Result a = BillBatchParser.parse(pdf, "浦发-工资卡");
        BillBatchParser.Result b = BillBatchParser.parse(pdf, "换个显示别名");
        // B1：恢复 legacy 指纹，不再用 platform|txn 合并无法证明同一账户的来源。
        assertNotEquals(a.getRows().get(0).sourceRefHash, b.getRows().get(0).sourceRefHash);
    }

    @Test
    void scannedPdfOnlyProducesPendingPlaceholderRows() throws Exception {
        BillBatchParser.Result result = BillBatchParser.parse(scannedPdf(), "浦发-扫描件");
        assertEquals(BillBatchParser.TYPE_BANK_PDF, result.getSourceType());
        assertEquals(1, result.getRows().size());
        BillBatchParser.Row row = result.getRows().get(0);
        assertEquals(0, row.status);
        assertEquals("SCANNED_PDF", row.reasonCode);
        assertTrue(row.reasonText.contains("第1页"));
        assertNotNull(row.sourceRefHash);

        BillBatchParser.Result many = BillBatchParser.parse(scannedPdfPages(18), "浦发-扫描件-18");
        assertEquals(18, many.getRows().size());
        assertEquals("SCANNED_PDF", many.getRows().get(17).reasonCode);
        assertTrue(many.getRows().get(17).reasonText.contains("第18页"));
    }

    @Test
    void externalPaymentRuleAllowsOnlyVerifiedSingleWalletPurpose() {
        String header = "交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商户订单号,备注,\n";
        String rows = "2026-11-18 09:00:00,充值缴费,上海市自来水有限公司,acc,水费,支出,17.10,余额,交易成功,TXN-WATER-1,M1,,\n"
                + "2026-11-20 14:00:00,转账,某某家电维修部,acc,上门维修,支出,188.50,招商银行储蓄卡,交易成功,TXN-REPAIR-1,M2,,\n"
                + "2026-11-21 10:00:00,转账,本人,acc,账户互转,支出,50.00,余额,交易成功,TXN-SELF-1,M3,,\n"
                + "2026-11-22 10:00:00,充值缴费,上海市自来水有限公司,acc,水费,支出,30.00,花呗&余额宝,交易成功,TXN-MIXED-1,M4,,\n"
                + "2026-11-23 10:00:00,转账,维修部,acc,维修,支出,20.00,余额,交易关闭,TXN-CLOSED-1,M5,,\n";
        BillBatchParser.Result result = BillBatchParser.parse((header + rows).getBytes(java.nio.charset.StandardCharsets.UTF_8),
                "支付宝-生活缴费");
        List<BillBatchParser.Row> parsed = result.getRows();
        assertEquals("NEEDS_MAPPING", parsed.get(0).reasonCode);
        assertEquals(1, parsed.get(0).direction);
        assertEquals("NEEDS_MAPPING", parsed.get(1).reasonCode);
        assertEquals("SPECIAL_TYPE", parsed.get(2).reasonCode);
        assertEquals("SPECIAL_TYPE", parsed.get(3).reasonCode);
        assertEquals(2, parsed.get(4).status);
        assertEquals("STATUS_CLOSED", parsed.get(4).reasonCode);
    }

    @Test
    void actualPufaLayoutCompactDateSignedAmountAndNoSerialStaysPending() throws Exception {
        BillBatchParser.Result result = BillBatchParser.parse(actualLayoutPdf(36), "浦发-工资卡-8022");
        assertEquals(BillBatchParser.TYPE_BANK_PDF, result.getSourceType());
        assertEquals(72, result.getRows().size());
        BillBatchParser.Row first = result.getRows().get(0);
        assertEquals("MISSING_TXN", first.reasonCode);
        assertEquals(1, first.direction);
        assertEquals(0, new java.math.BigDecimal("17.10").compareTo(first.amount));
        assertEquals(java.time.LocalDateTime.of(2026, 10, 4, 10, 10, 10), first.occurredAt);
        assertFalse(first.sourceRemark.contains("6217000012348022"));
        assertFalse(first.sourceRemark.contains("6217000099998888"));

        BillBatchParser.Row credit = result.getRows().get(1);
        assertEquals(2, credit.direction);
        assertEquals("MISSING_TXN", credit.reasonCode);
        assertEquals(0, new java.math.BigDecimal("188.50").compareTo(credit.amount));
    }

    @Test
    void pdfPageAndByteLimitsAreBounded() throws Exception {
        assertThrows(com.bitledger.utils.ServiceException.class,
                () -> BillBatchParser.parse(actualLayoutPdf(41), "浦发-超页"));
        byte[] tooLarge = new byte[5 * 1024 * 1024 + 1];
        tooLarge[0] = '%';
        tooLarge[1] = 'P';
        tooLarge[2] = 'D';
        tooLarge[3] = 'F';
        tooLarge[4] = '-';
        com.bitledger.utils.ServiceException ex = assertThrows(com.bitledger.utils.ServiceException.class,
                () -> BillBatchParser.parse(tooLarge, "浦发-超大"));
        assertEquals(com.bitledger.enums.ErrorCodeConstants.BILL_BATCH_PDF_FILE_TOO_LARGE.getCode(), ex.getCode());
    }

    private static byte[] actualLayoutPdf(int pages) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType0Font font = PDType0Font.load(doc, new File(FONT));
            for (int pageNo = 1; pageNo <= pages; pageNo++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 8);
                    cs.setLeading(12);
                    cs.newLineAtOffset(24, 800);
                    cs.showText("日期 时间 交易账号 交易名称 交易金额 账户余额 交易对方 对方账号 摘要");
                    cs.newLine();
                    cs.showText("20261004 101010 6217000012348022 消费 -17.10 1000.00 上海市自来水有限公司 6217000099998888 水费");
                    cs.newLine();
                    cs.showText("20261005 111111 6217000012348022 退款 +188.50 1188.50 某商户 6217000077776666 退款");
                    cs.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void splitSerialPrefixesAreNotMergedOrWritten() throws Exception {
        BillBatchParser.Result result = BillBatchParser.parse(splitSerialPdf(), "浦发-拆分流水号");
        assertEquals(2, result.getRows().size());
        assertEquals("MISSING_TXN", result.getRows().get(0).reasonCode);
        assertEquals("MISSING_TXN", result.getRows().get(1).reasonCode);
        assertFalse("DUPLICATE_IN_BATCH".equals(result.getRows().get(0).reasonCode));
        assertFalse("DUPLICATE_IN_BATCH".equals(result.getRows().get(1).reasonCode));
    }

    private static byte[] splitSerialPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, new File(FONT));
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 9);
                cs.setLeading(16);
                cs.newLineAtOffset(36, 760);
                cs.showText("交易日期 交易时间 交易账号 摘要 对方户名 支出金额 余额 交易状态 交易流水号");
                cs.newLine();
                cs.showText("2026-12-02 09:10:00 6217000012348022 水费 上海市自来水有限公司 17.10 982.90 交易成功 PF20261202 0001");
                cs.newLine();
                cs.showText("2026-12-02 10:10:00 6217000012348022 水费 上海市自来水有限公司 18.10 964.80 交易成功 PF20261202 0002");
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] textPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            PDType0Font font = PDType0Font.load(doc, new File(FONT));
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(font, 9);
                cs.setLeading(16);
                cs.newLineAtOffset(36, 760);
                String[] lines = {
                        "浦发银行交易明细",
                        "交易日期 交易时间 交易账号 摘要 对方户名 支出金额 余额 交易状态 交易流水号",
                        "2026-11-18 09:10:00 6217000012348022 水费 上海市自来水有限公司 17.10 982.90 交易成功 PF202611180001",
                        "2026-11-20 14:00:00 6217000012348022 维修 某某家电维修部 188.50 794.40 交易成功 PF202611200002",
                        "2026-11-21 12:00:00 6217000012348022 餐饮 某餐厅 100.00 694.40 交易成功 PF202611210003",
                        "2026-11-22 10:00:00 6217000012348022 转账 本人账户 50.00 644.40 交易成功 PF202611220004",
                        "2026-11-23 10:00:00 6217000012348022 退款 某商户 20.00 664.40 交易成功 PF202611230005",
                        "2026-11-24 10:00:00 6217000012348022 水费 自来水 30.00 634.40 交易失败 PF202611240006"
                };
                for (String line : lines) {
                    cs.showText(line);
                    cs.newLine();
                }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] scannedPdf() throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            BufferedImage image = new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB);
            image.setRGB(0, 0, 0xFFFFFF);
            PDImageXObject pdImage = LosslessFactory.createFromImage(doc, image);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(pdImage, 40, 700, 40, 40);
            }
            doc.save(out);
            return out.toByteArray();
        } catch (Exception e) {
            // 无图形环境时用一个空页面模拟“无文字层”
            try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                doc.addPage(new PDPage());
                doc.save(out);
                return out.toByteArray();
            }
        }
    }

    private static byte[] scannedPdfPages(int pages) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
