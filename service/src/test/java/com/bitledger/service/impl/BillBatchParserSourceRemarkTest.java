package com.bitledger.service.impl;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 持久备注口径：真实备注 → 可证收款方（仅支出方向）→ 空；商品说明不再作为备注来源。
 * <p>方向约束（B1）：收入/未知方向的「交易对方」可能是付款方或身份不明，不得冒充收款方。
 * <p>同时确认取证文本（电费/例外证据）口径未回归。
 */
class BillBatchParserSourceRemarkTest {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Test
    void preferRealNoteThenPayeeThenEmpty() {
        // 真实原备注优先，且不受方向影响
        assertEquals("午餐报销", BillBatchParser.remarkFromSource("午餐报销", "某商户", true));
        assertEquals("午餐报销", BillBatchParser.remarkFromSource("午餐报销", "某商户", false));
        // 支出：备注占位 → 用真实收款方
        assertEquals("狗咂烧烤", BillBatchParser.remarkFromSource("/", "狗咂烧烤", true));
        // 收入/未知：对手可能是付款方或身份不明，不得冒充收款方（即便看起来像人名/机构）
        assertEquals("", BillBatchParser.remarkFromSource("/", "张三", false));
        assertEquals("", BillBatchParser.remarkFromSource("/", "某某科技有限公司", false));
        // 支出方向下的非收款方主体 → 空
        assertEquals("", BillBatchParser.remarkFromSource("/", "财付通支付科技有限公司", true));
        assertEquals("", BillBatchParser.remarkFromSource("/", "支付宝（中国）网络技术有限公司", true));
        assertEquals("", BillBatchParser.remarkFromSource("/", "花呗", true));
        assertEquals("", BillBatchParser.remarkFromSource("/", "余额宝", true));
        assertEquals("", BillBatchParser.remarkFromSource("/", "零钱通", true));
        assertEquals("", BillBatchParser.remarkFromSource("/", "微信零钱", true));
        // 掩码（半角/全角）→ 空
        assertEquals("", BillBatchParser.remarkFromSource("/", "**龙", true));
        assertEquals("", BillBatchParser.remarkFromSource("/", "＊＊龙", true));
        // 纯编号 → 空
        assertEquals("", BillBatchParser.remarkFromSource("/", "202610152300144922", true));
        // 无任何可用值 → 空
        assertEquals("", BillBatchParser.remarkFromSource("/", "/", true));
    }

    @Test
    void productIsNotRemarkSource() {
        // 备注为空且无收款方 → 空，即便商品说明有内容
        assertEquals("", BillBatchParser.remarkFromSource("", "", true));
        // 而取证口径仍可使用商品说明（既有 meaningfulRemark 不变）
        assertEquals("水费充值(01003939)",
                BillBatchParser.meaningfulRemark("/", "水费充值(01003939)", "南京丰源水务建设有限公司"));
    }

    @Test
    void aliIncomeNeverUsesCounterpartyAsPayee() {
        // 收入 + 占位备注 + 对方人名 → 空（不得把付款方当收款方）
        List<BillBatchParser.Row> income = parseAli(aliRow("其他", "张三", "", "收入", "0.80", "/", "已到账", "/"));
        assertEquals("", income.get(0).sourceRemark);

        // 收入 + 真实原备注 → 仍用备注（方向不限制真实备注）
        List<BillBatchParser.Row> withNote = parseAli(aliRow("其他", "张三", "", "收入", "0.80", "/", "已到账",
                "打开拼多多，领更多现金红包"));
        assertEquals("打开拼多多，领更多现金红包", withNote.get(0).sourceRemark);

        // 支出 + 占位备注 → 用真实收款方
        List<BillBatchParser.Row> expense = parseAli(
                aliRow("餐饮美食", "南京某面馆", "面", "支出", "12.00", "余额", "交易成功", "/"));
        assertEquals("南京某面馆", expense.get(0).sourceRemark);

        // 支出 + 收款方为支付渠道 → 空
        List<BillBatchParser.Row> channel = parseAli(
                aliRow("其他", "零钱通", "", "支出", "1.00", "零钱通", "交易成功", "/"));
        assertEquals("", channel.get(0).sourceRemark);
    }

    @Test
    void wechatIncomeNeverUsesCounterpartyAsPayee() throws Exception {
        List<BillBatchParser.Row> rows = BillBatchParser.parse(wechatWorkbook(), "微信-测试账户").getRows();
        assertEquals(2, rows.size());
        // 收入 + 占位备注 + 对方人名 → 空
        assertEquals("", rows.get(0).sourceRemark);
        // 支出 + 占位备注 → 用真实收款方
        assertEquals("某商户", rows.get(1).sourceRemark);
    }

    @Test
    void evidenceRulesUnchanged() {
        // 电费定点放行仍按取证文本判定
        List<BillBatchParser.Row> e = parseAli(aliRow("充值缴费", "南京供电公司",
                "电费自动缴费-首开南岸潮鸣", "支出", "100.00", "花呗", "交易成功", "/"));
        assertEquals("NEEDS_MAPPING", e.get(0).reasonCode);

        // UNKNOWN_TYPE 例外证据由既有 BillBatchParserUnknownTypeEvidenceTest 覆盖（结构化类型 + 否定标记）；
        // 此处只确认“其他”仍保持普通 UNKNOWN_TYPE，不放宽。
        List<BillBatchParser.Row> u = parseAli(aliRow("其他", "拼多多", "", "收入", "1.00", "/", "已到账",
                "打开拼多多，领更多现金红包"));
        assertEquals("UNKNOWN_TYPE", u.get(0).reasonCode);
    }

    private String aliRow(String type, String payee, String product, String dir, String amount,
                          String channel, String status, String note) {
        return "2026-03-01 10:00:00," + type + "," + payee + ",acc," + product + ","
                + dir + "," + amount + "," + channel + "," + status + ",TXN-" + amount + ",M1," + note + ",";
    }

    private List<BillBatchParser.Row> parseAli(String row) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        sb.append(row).append('\n');
        return BillBatchParser.parse(sb.toString().getBytes(GB18030), "支付宝-测试账户").getRows();
    }

    /**
     * 合成微信 XLSX：第 1 行收入（对方人名 + 占位备注），第 2 行支出（真实商户 + 占位备注）。
     */
    private byte[] wechatWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            var sheet = wb.createSheet("Sheet1");
            String[] headers = {"交易时间", "交易类型", "交易对方", "商品", "收/支", "金额(元)", "支付方式", "当前状态",
                    "交易单号", "商户单号", "备注"};
            var header = sheet.createRow(17);
            for (int i = 0; i < headers.length; i++) {
                header.createCell(i).setCellValue(headers[i]);
            }
            String[][] rows = {
                    {"2026-11-01 10:00:00", "商户消费", "李四", "", "收入", "8.80", "/", "已到账", "WX-INCOME-1", "M1", "/"},
                    {"2026-11-02 10:00:00", "商户消费", "某商户", "", "支出", "12.00", "零钱通", "支付成功",
                            "WX-EXPENSE-1", "M2", "/"},
            };
            for (int i = 0; i < rows.length; i++) {
                var row = sheet.createRow(18 + i);
                for (int c = 0; c < rows[i].length; c++) {
                    if (c == 5) {
                        row.createCell(c).setCellValue(Double.parseDouble(rows[i][c]));
                    } else {
                        row.createCell(c).setCellValue(rows[i][c]);
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }
}
