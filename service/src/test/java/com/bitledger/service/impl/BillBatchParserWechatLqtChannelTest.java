package com.bitledger.service.impl;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 微信零钱通渠道例外：仅当支付方式完整值为「零钱通」时，不把渠道值当成内部划转，
 * 让原「转账」标签的对外支出进入本人确认（EXTERNAL_PAYMENT_CONFIRM，pending），
 * 不自动 ready；内部划转、混合渠道、退款/失败仍不可确认。
 */
class BillBatchParserWechatLqtChannelTest {

    /** 与 BillBatchParser 内部 ROW_PENDING / ROW_READY 对齐（常量私有，此处只做语义断言）。 */
    private static final int PENDING = 0;
    private static final int READY = 1;

    @Test
    void externalTransferViaSoleLqtChannelEntersOwnerConfirm() throws Exception {
        // 真实样本形态：¥188.50 对外售后，用途无维修关键词，原标签「转账」，渠道「零钱通」
        BillBatchParser.Row row = parseOne("转账", "某售后服务中心", "", "支出", "188.50", "零钱通",
                "对方已收钱", "WX-LQT-EXT-1");

        assertEquals("EXTERNAL_PAYMENT_CONFIRM", row.reasonCode);
        assertEquals(PENDING, row.status);
        assertNotEquals(READY, row.status);
        // 原标签/渠道/金额保持不变，不因渠道例外改写来源事实
        assertEquals("转账", row.summary);
        assertEquals("WECHAT", row.sourceChannel);
        assertEquals(new BigDecimal("188.50"), row.amount);
        assertEquals("某售后服务中心", row.sourceRemark);
    }

    @Test
    void internalOrAlertingLqtRowsAreNotOwnerConfirmable() throws Exception {
        // 交易对方就是渠道本身：仍拒绝
        assertNotOwnerConfirmable(parseOne("转账", "零钱通", "", "支出", "10.00", "零钱通",
                "对方已收钱", "WX-LQT-PAYEE"));
        // 用途/商品说明出现零钱通：仍拒绝
        assertNotOwnerConfirmable(parseOne("转账", "某售后服务中心", "零钱通转出", "支出", "10.00", "零钱通",
                "对方已收钱", "WX-LQT-PURPOSE"));
        // 状态明示已转入零钱通（通用 isSuccess 视为成功）：仍拒绝
        assertNotOwnerConfirmable(parseOne("转账", "某售后服务中心", "", "支出", "10.00", "零钱通",
                "已转入零钱通", "WX-LQT-STATUS"));
        // 状态明示已存入零钱（自有账户）：仍拒绝
        assertNotOwnerConfirmable(parseOne("转账", "某售后服务中心", "", "支出", "10.00", "零钱通",
                "已存入零钱", "WX-LQT-DEPOSIT"));
        // 结构化类型含零钱通：仍拒绝
        assertNotOwnerConfirmable(parseOne("零钱通转账", "某售后服务中心", "", "支出", "10.00", "零钱通",
                "对方已收钱", "WX-LQT-TYPE"));
        // 收款方为本人类内部划转：仍拒绝
        assertNotOwnerConfirmable(parseOne("转账", "本人", "", "支出", "10.00", "零钱通",
                "对方已收钱", "WX-LQT-SELF"));
    }

    @Test
    void mixedChannelRefundAndFailureAreNotOwnerConfirmable() throws Exception {
        // 零钱通 + 优惠 / 组合渠道：不放宽
        assertNotOwnerConfirmable(parseOne("转账", "某售后服务中心", "", "支出", "10.00", "零钱通&优惠",
                "对方已收钱", "WX-LQT-MIXED"));
        assertNotOwnerConfirmable(parseOne("转账", "某售后服务中心", "", "支出", "10.00", "零钱通 优惠",
                "对方已收钱", "WX-LQT-MIXED2"));
        // 退款 / 失败：仍不可确认
        assertEquals("REFUND", parseOne("退款", "某售后服务中心", "", "支出", "10.00", "零钱通",
                "已退款", "WX-LQT-REFUND").reasonCode);
        BillBatchParser.Row failed = parseOne("转账", "某售后服务中心", "", "支出", "10.00", "零钱通",
                "支付失败", "WX-LQT-FAIL");
        assertEquals("STATUS_CLOSED", failed.reasonCode);
        assertEquals(2, failed.status);
    }

    @Test
    void existingWechatChangeChannelBehaviorUnchanged() throws Exception {
        // 原「微信零钱」渠道的对外转账仍进入本人确认（本修复不改变既有路径）
        BillBatchParser.Row row = parseOne("转账", "某售后服务中心", "", "支出", "10.00", "微信零钱",
                "对方已收钱", "WX-CHANGE-1");
        assertEquals("EXTERNAL_PAYMENT_CONFIRM", row.reasonCode);
        assertEquals("WECHAT", row.sourceChannel);
    }

    private void assertNotOwnerConfirmable(BillBatchParser.Row row) {
        assertNotEquals("EXTERNAL_PAYMENT_CONFIRM", row.reasonCode);
        assertEquals(PENDING, row.status);
        assertNotEquals(READY, row.status);
    }

    private BillBatchParser.Row parseOne(String type, String payee, String product, String dir, String amount,
                                         String channel, String status, String txn) throws Exception {
        List<BillBatchParser.Row> rows = BillBatchParser.parse(
                wechatWorkbook(type, payee, product, dir, amount, channel, status, txn), "微信-测试账户").getRows();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private byte[] wechatWorkbook(String type, String payee, String product, String dir, String amount,
                                  String channel, String status, String txn) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Sheet1");
            String[] headers = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态",
                    "交易单号", "商户单号", "备注"};
            var header = sheet.createRow(17);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            String[] values = {"2026-12-02 10:00:00", type, payee, product, dir, amount, channel, status,
                    txn, "M1", "/"};
            var row = sheet.createRow(18);
            for (int c = 0; c < values.length; c++) {
                if (c == 5) {
                    row.createCell(c).setCellValue(Double.parseDouble(values[c]));
                } else {
                    row.createCell(c).setCellValue(values[c]);
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
