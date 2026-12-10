package com.bitledger.service.impl;

import com.bitledger.pojo.BillBatchRow;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 私有备注不得随 @Data toString 泄漏到日志。
 */
class BillBatchRowPrivacyTest {

    @Test
    void toStringDoesNotExposeSourceRemark() {
        BillBatchRow row = new BillBatchRow();
        row.setSummary("商户消费");
        row.setSourceRemark("敏感原账单备注");
        String text = row.toString();
        assertTrue(text.contains("商户消费"), text);
        assertFalse(text.contains("敏感原账单备注"), text);
    }
}
