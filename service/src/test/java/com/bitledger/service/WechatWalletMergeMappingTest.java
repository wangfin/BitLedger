package com.bitledger.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WechatWalletMergeMappingTest {

    @Test
    void archivedMarkerUsesExactLedgerWalletAndNonEnabledStatusOnly() {
        long ledgerId = WechatWalletMergeMapping.DAILY_LEDGER_ID;
        long sourceId = WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID;

        assertTrue(WechatWalletMergeMapping.isArchivedSource(ledgerId, sourceId, 1));
        assertFalse(WechatWalletMergeMapping.isArchivedSource(ledgerId, sourceId, 0));
        assertFalse(WechatWalletMergeMapping.isArchivedSource(ledgerId, sourceId + 200, 1));
        assertFalse(WechatWalletMergeMapping.isArchivedSource(ledgerId + 100, sourceId, 1));
    }
}
