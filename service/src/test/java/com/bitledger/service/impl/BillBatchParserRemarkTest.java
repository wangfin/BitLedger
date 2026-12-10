package com.bitledger.service.impl;

import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 原账单备注提取与电费自动缴费定点放行的解析层用例（无 DB、无生产）。
 */
class BillBatchParserRemarkTest {

    private static final Charset GB18030 = Charset.forName("GB18030");

    @Test
    void remarkPrefersSourceNoteThenProduct() {
        assertEquals("发票报销用", remark("发票报销用", "商品说明", "商户甲"));
        assertEquals("水费充值(01003939)", remark("/", "水费充值(01003939)", "南京丰源水务"));
        assertEquals("", remark("/", "/", "商户甲"));
        assertEquals("", remark("", "商户甲", "商户甲"));
        assertEquals("", remark("备注", "说明", "商户甲"));
    }

    @Test
    void remarkKeepsMeaningfulNumbersAndDropsReferenceIds() {
        String plan = remark("/", "付费音乐包业务自动续费31天(为900000001购买)", "腾讯");
        assertTrue(plan.contains("31天"), plan);
        assertFalse(plan.contains("900000001"), plan);

        String refund = remark("/", "退款-商户单号XP1926101723101338452737000465", "拼多多平台商户");
        assertEquals("退款", refund);

        String water = remark("/", "水费充值(01003939)", "南京丰源水务建设有限公司");
        assertEquals("水费充值(01003939)", water);

        String card = remark("/", "浦发银行储蓄卡(8022)自动还款", "浦发银行");
        assertTrue(card.contains("8022"), card);

        // 型号/标题/日期区间不得因英数段较长被删
        assertEquals("iPhone15ProMax", remark("/", "iPhone15ProMax", "某数码店"));
        assertEquals("MacBookAirM2 到手", remark("/", "MacBookAirM2 到手", "某数码店"));
        assertEquals("ThinkPadX1Carbon2024", remark("/", "ThinkPadX1Carbon2024", "某数码店"));
        String title = remark("/", "16iPhone15promax 手机壳", "某店");
        assertTrue(title.contains("16iPhone15promax"), title);
        assertEquals("会员年费20260101-20261231", remark("会员年费20260101-20261231", "/", "某会员"));

        // 长数字流水/账号仍不进备注
        assertFalse(remark("/", "转账2026101523001449221421628679", "某").contains("2026101523001449221421628679"));
    }

    @Test
    void remarkIsCappedAt255() {
        String longText = "电费自动缴费-" + "说明".repeat(200);
        String remark = remark("/", longText, "供电公司");
        assertEquals(255, remark.length());
        assertTrue(remark.startsWith("电费自动缴费-"));
    }

    @Test
    void electricAutoPayEntersOrdinaryMappingOnlyForNarrowCombination() {
        assertEquals("NEEDS_MAPPING", parseOne(aliRow("充值缴费", "南京供电公司", "电费自动缴费-首开南岸潮鸣",
                "支出", "100.00", "花呗", "交易成功")));

        // 邻接负例：退款、失败、收入、混合红包、非电费、非充值缴费类目、其他类型
        assertEquals("REFUND", parseOne(aliRow("充值缴费", "南京供电公司", "退款-电费自动缴费",
                "支出", "100.00", "花呗", "退款成功")));
        assertEquals("STATUS_CLOSED", excludedCode(aliRow("充值缴费", "南京供电公司", "电费自动缴费-首开南岸潮鸣",
                "支出", "100.00", "花呗", "交易关闭")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", "电费自动缴费-首开南岸潮鸣",
                "收入", "100.00", "花呗", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", "电费自动缴费-首开南岸潮鸣",
                "支出", "100.00", "花呗&红包", "交易成功")));
        // 水费属于本次新增的单钱包对外付款（生活缴费）规则；话费仍保持特殊语义。
        assertEquals("NEEDS_MAPPING", parseOne(aliRow("充值缴费", "南京供电公司", "水费自动缴费-首开南岸潮鸣",
                "支出", "100.00", "花呗", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "某平台", "话费自动缴费",
                "支出", "100.00", "花呗", "交易成功")));
        assertEquals("UNKNOWN_TYPE", parseOne(aliRow("其他", "南京供电公司", "电费自动缴费-首开南岸潮鸣",
                "支出", "100.00", "花呗", "交易成功")));
    }

    @Test
    void electricExceptionExcludesMixedAndSubsidizedChannels() {
        String product = "电费自动缴费-首开南岸潮鸣";
        assertEquals("NEEDS_MAPPING", parseOne(aliRow("充值缴费", "南京供电公司", product,
                "支出", "100.00", "花呗", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", product,
                "支出", "100.00", "花呗&余额宝", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", product,
                "支出", "100.00", "账户余额&优惠券", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", product,
                "支出", "100.00", "账户余额&营销现金", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", product,
                "支出", "100.00", "花呗&立减", "交易成功")));
        assertEquals("SPECIAL_TYPE", parseOne(aliRow("充值缴费", "南京供电公司", product,
                "支出", "100.00", "集分宝", "交易成功")));
    }

    @Test
    void electricExceptionDoesNotOverrideSpecialFundStatus() {
        assertEquals("SPECIAL_TYPE", parseWithFund("2026-03-01 10:00:00,充值缴费,南京供电公司,acc,"
                + "电费自动缴费-首开南岸潮鸣,支出,100.00,花呗,交易成功,TXN-F1,M1,,资金转移,"));
        assertEquals("SPECIAL_TYPE", parseWithFund("2026-03-01 10:00:00,充值缴费,南京供电公司,acc,"
                + "电费自动缴费-首开南岸潮鸣,支出,100.00,花呗,交易成功,TXN-F2,M1,,冻结,"));
        assertEquals("SPECIAL_TYPE", parseWithFund("2026-03-01 10:00:00,充值缴费,南京供电公司,acc,"
                + "电费自动缴费-首开南岸潮鸣,支出,100.00,花呗,交易成功,TXN-F3,M1,,解冻,"));
    }

    private String remark(String note, String product, String merchant) {
        return BillBatchParser.meaningfulRemark(note, product, merchant);
    }

    private String aliRow(String type, String merchant, String product, String direction,
                          String amount, String channel, String status) {
        return "2026-03-01 10:00:00," + type + "," + merchant + ",acc," + product + ","
                + direction + "," + amount + "," + channel + "," + status + ",TXN-" + amount + ",M1," + ",";
    }

    private String parseOne(String row) {
        List<BillBatchParser.Row> rows = parse(row);
        assertEquals(1, rows.size());
        return rows.get(0).reasonCode;
    }

    private String parseWithFund(String row) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,资金状态,\n");
        sb.append(row).append('\n');
        List<BillBatchParser.Row> rows = BillBatchParser.parse(sb.toString().getBytes(GB18030), "支付宝-测试账户").getRows();
        assertEquals(1, rows.size());
        return rows.get(0).reasonCode;
    }

    private String excludedCode(String row) {
        List<BillBatchParser.Row> rows = parse(row);
        assertEquals(1, rows.size());
        assertEquals(2, rows.get(0).status);
        return rows.get(0).reasonCode;
    }

    private List<BillBatchParser.Row> parse(String row) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 23; i++) {
            sb.append("说明\n");
        }
        sb.append("交易时间,交易分类,交易对方,对方账号,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号,商家订单号,备注,\n");
        sb.append(row).append('\n');
        return BillBatchParser.parse(sb.toString().getBytes(GB18030), "支付宝-测试账户").getRows();
    }
}
