package com.bitledger.service;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillRemarkRepairItemBO;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 备注修复清单的严格规范化与摘要：跨语言固定摘要值 + 非法输入整批拒绝。
 * <p>清单为合成数据，不含真实账单内容。
 */
class BillRemarkRepairManifestTest {

    private static final long LEDGER_ID = 900000000000000001L;

    private static final String PURPOSE = "it-remark-repair";

    private static final String H1 = "b6835bb6ca5dc34c0334ac6f252738eb207db1f983153306f6c78301b0d54251";

    private static final String H2 = "46be40ffa3a97c44af8f428d82cab99fdc851d318baeeb0f1d545b74a9be2ae3";

    private static final String H3 = "7580c90c8aad88f528d0705ca38b358d68066abddc833836b56c9fe50ab9ed17";

    /**
     * 与插件（Node）侧测试共用的固定摘要：任一实现漂移都会在此失败。
     */
    private static final String EXPECTED_SHA = "3900224c23c93f8505bc3c217560ba37f8c6c38c74b43a4816a86502c68ab6d6";

    @Test
    void canonicalTextIsOrderIndependentAndDigestIsPinned() {
        List<BillRemarkRepairItemBO> shuffled = Arrays.asList(
                item("900000000000000102", 12, "900000000000000203", H3, "示例收款方二"),
                item("900000000000000101", 3, "900000000000000201", H1, "示例备注一"),
                item("900000000000000101", 7, "900000000000000202", H2, ""));

        List<BillRemarkRepairManifest.Entry> entries =
                BillRemarkRepairManifest.normalize(LEDGER_ID, PURPOSE, shuffled);
        String canonical = BillRemarkRepairManifest.canonicalText(LEDGER_ID, PURPOSE, entries);

        assertEquals("v1|remark-repair|900000000000000001|it-remark-repair\n"
                + "900000000000000101|3|900000000000000201|" + H1 + "|R15:示例备注一\n"
                + "900000000000000101|7|900000000000000202|" + H2 + "|E\n"
                + "900000000000000102|12|900000000000000203|" + H3 + "|R18:示例收款方二\n", canonical);
        assertEquals(EXPECTED_SHA, BillRemarkRepairManifest.sha256(canonical));
    }

    @Test
    void requestOrderDoesNotChangeDigest() {
        List<BillRemarkRepairItemBO> a = Arrays.asList(
                item("900000000000000101", 3, "900000000000000201", H1, "示例备注一"),
                item("900000000000000101", 7, "900000000000000202", H2, ""),
                item("900000000000000102", 12, "900000000000000203", H3, "示例收款方二"));
        List<BillRemarkRepairItemBO> b = new ArrayList<>(a);
        java.util.Collections.reverse(b);
        assertEquals(digest(a), digest(b));
    }

    @Test
    void missingRemarkIsRejectedNotTreatedAsEmpty() {
        BillRemarkRepairItemBO missing = item("900000000000000101", 3, "900000000000000201", H1, null);
        missing.setRemarkPresent(false);
        assertInvalid(Arrays.asList(missing));
    }

    @Test
    void rejectsNonCanonicalIdentifiers() {
        assertInvalid(Arrays.asList(item("0900000000000000101", 3, "900000000000000201", H1, "x")));
        assertInvalid(Arrays.asList(item("900000000000000101", 3, "900000000000000201 ", H1, "x")));
        assertInvalid(Arrays.asList(item("900000000000000101", 0, "900000000000000201", H1, "x")));
        assertInvalid(Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1.toUpperCase(), "x")));
    }

    @Test
    void rejectsDuplicateRowsOrBills() {
        assertInvalid(Arrays.asList(
                item("900000000000000101", 3, "900000000000000201", H1, "a"),
                item("900000000000000101", 3, "900000000000000202", H2, "b")));
        assertInvalid(Arrays.asList(
                item("900000000000000101", 3, "900000000000000201", H1, "a"),
                item("900000000000000101", 4, "900000000000000201", H2, "b")));
    }

    @Test
    void rejectsUnsafeRemarkShapes() {
        assertInvalid(Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1, "a\nb")));
        assertInvalid(Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1, " 前导空格")));
        assertInvalid(Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1, "   ")));
        assertInvalid(Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1, repeat("字", 129))));
        assertEquals(128, BillRemarkRepairManifest.normalize(LEDGER_ID, PURPOSE,
                Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1, repeat("字", 128)))).get(0)
                .remark.length());
    }

    @Test
    void rejectsTooManyRowsOrBadPurpose() {
        List<BillRemarkRepairItemBO> tooMany = new ArrayList<>();
        for (int i = 1; i <= BillRemarkRepairManifest.MAX_ROWS + 1; i++) {
            tooMany.add(item("900000000000000101", i, String.valueOf(900000000000000000L + i), H1, "x"));
        }
        assertInvalid(tooMany);
        assertThrows(ServiceException.class, () -> BillRemarkRepairManifest.normalize(LEDGER_ID, "用途 含空格",
                Arrays.asList(item("900000000000000101", 3, "900000000000000201", H1, "x"))));
    }

    @Test
    void normalizeShaAcceptsOnlyEmptyOrLowerHex64() {
        assertEquals("", BillRemarkRepairManifest.normalizeSha(null));
        assertEquals("", BillRemarkRepairManifest.normalizeSha("   "));
        assertEquals(H1, BillRemarkRepairManifest.normalizeSha(H1.toUpperCase()));
        assertThrows(ServiceException.class, () -> BillRemarkRepairManifest.normalizeSha("abc"));
    }

    private String digest(List<BillRemarkRepairItemBO> items) {
        List<BillRemarkRepairManifest.Entry> entries =
                BillRemarkRepairManifest.normalize(LEDGER_ID, PURPOSE, items);
        return BillRemarkRepairManifest.sha256(BillRemarkRepairManifest.canonicalText(LEDGER_ID, PURPOSE, entries));
    }

    private void assertInvalid(List<BillRemarkRepairItemBO> items) {
        ServiceException e = assertThrows(ServiceException.class,
                () -> BillRemarkRepairManifest.normalize(LEDGER_ID, PURPOSE, items));
        assertTrue(e.getCode().equals(ErrorCodeConstants.BILL_REMARK_REPAIR_MANIFEST_INVALID.getCode()),
                "unexpected code " + e.getCode());
    }

    private static String repeat(String unit, int times) {
        StringBuilder sb = new StringBuilder(unit.length() * times);
        for (int i = 0; i < times; i++) {
            sb.append(unit);
        }
        return sb.toString();
    }

    private BillRemarkRepairItemBO item(String batchId, int rowNo, String billId, String hash, String remark) {
        BillRemarkRepairItemBO item = new BillRemarkRepairItemBO();
        item.setBatchId(batchId);
        item.setRowNo(String.valueOf(rowNo));
        item.setBillId(billId);
        item.setSourceRefHash(hash);
        item.setRemark(remark);
        item.setRemarkPresent(true);
        return item;
    }
}
