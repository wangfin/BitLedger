package com.bitledger.service.impl;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 受限 UNKNOWN_TYPE 例外的服务端结构化证据（无 DB）：只有平台结构化类型字段精确命中、
 * 方向/成功状态/资金状态/渠道/否定标记均满足时才给出证据码；其余保持 UNKNOWN_TYPE。
 */
class BillBatchParserUnknownTypeEvidenceTest {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Test
    void cashRewardAndSubscriptionGetEvidenceCodes() {
        assertEquals("UNKNOWN_TYPE_CASH_REWARD",
                parseOne(row("现金奖励", "收入", "1.00", "交易成功", "已到账", "", "TXN-EV-R1")));
        assertEquals("UNKNOWN_TYPE_SUBSCRIPTION",
                parseOne(row("软件订阅", "支出", "12.00", "交易成功", "", "", "TXN-EV-S1")));
    }

    @Test
    void genericUnknownTypeStaysUnproven() {
        // reasonCode==UNKNOWN_TYPE 本身不证普通收支：类型不明、仅备注自称、方向不符均不给出证据
        assertEquals("UNKNOWN_TYPE", parseOne(row("其他", "收入", "1.00", "交易成功", "", "现金奖励", "TXN-EV-U1")));
        assertEquals("UNKNOWN_TYPE", parseOne(row("现金奖励", "支出", "1.00", "交易成功", "", "", "TXN-EV-U2")));
        assertEquals("UNKNOWN_TYPE", parseOne(row("软件订阅", "收入", "12.00", "交易成功", "", "", "TXN-EV-U3")));
        assertEquals("UNKNOWN_TYPE", parseOne(row("其他", "支出", "12.00", "交易成功", "", "软件订阅", "TXN-EV-U4")));
    }

    @Test
    void couponRefundTransferAndFundStatusAreNeverEvidence() {
        assertEquals("UNKNOWN_TYPE",
                parseOne(row("现金奖励", "收入", "1.00", "交易成功", "", "优惠券奖励", "TXN-EV-N1")));
        assertEquals("UNKNOWN_TYPE",
                parseOne(row("现金奖励", "收入", "1.00", "交易成功", "", "红包到账", "TXN-EV-N2")));
        assertEquals("UNKNOWN_TYPE",
                parseOne(row("软件订阅", "支出", "12.00", "交易成功", "", "退款", "TXN-EV-N3")));
        assertEquals("UNKNOWN_TYPE",
                parseOne(row("软件订阅", "支出", "12.00", "交易成功", "", "使用代金券", "TXN-EV-N4")));
        assertEquals("SPECIAL_TYPE",
                parseOne(row("现金奖励", "收入", "1.00", "交易成功", "资金转移", "", "TXN-EV-N5")));
        assertEquals("SPECIAL_TYPE",
                parseOne(row("现金奖励", "收入", "1.00", "交易成功", "冻结", "", "TXN-EV-N6")));
    }

    @Test
    void closedStatusStaysExcludedBeforeEvidence() {
        List<BillBatchParser.Row> rows = parse(row("现金奖励", "收入", "1.00", "交易关闭", "", "", "TXN-EV-C1"));
        assertEquals(1, rows.size());
        assertEquals(2, rows.get(0).status);
        assertEquals("STATUS_CLOSED", rows.get(0).reasonCode);
    }

    @Test
    void duplicateInBatchDropsEvidence() {
        List<BillBatchParser.Row> rows = parse(
                row("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-EV-D1"),
                row("现金奖励", "收入", "1.00", "交易成功", "", "", "TXN-EV-D1"));
        assertEquals(2, rows.size());
        assertEquals("UNKNOWN_TYPE_CASH_REWARD", rows.get(0).reasonCode);
        assertEquals("DUPLICATE_IN_BATCH", rows.get(1).reasonCode);
    }

    private String row(String type, String direction, String amount, String status, String fund,
                       String remark, String txn) {
        return txn + ",M1,2026-03-01 10:00:00,,,支付宝网站," + type + ",平台,商品," + amount + ","
                + direction + "," + status + ",0.00,0.00," + remark + "," + fund;
    }

    private String parseOne(String row) {
        List<BillBatchParser.Row> rows = parse(row);
        assertEquals(1, rows.size());
        return rows.get(0).reasonCode;
    }

    private List<BillBatchParser.Row> parse(String... dataRows) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易号,商家订单号,交易创建时间,付款时间,最近修改时间,交易来源地,类型,交易对方,商品名称,")
                .append("金额（元）,收/支,交易状态,服务费（元）,成功退款（元）,备注,资金状态\n");
        for (String row : dataRows) {
            sb.append(row).append('\n');
        }
        return BillBatchParser.parse(sb.toString().getBytes(GB18030), "支付宝-流水账户").getRows();
    }
}
