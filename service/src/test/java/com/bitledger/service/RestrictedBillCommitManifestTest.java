package com.bitledger.service;

import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 受限补录清单的纯单元测试：只使用合成标识/摘要，不连接数据库、不读取任何真实账单。
 */
class RestrictedBillCommitManifestTest {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Test
    void parsesSyntheticA1AndRewardEntriesAndPinsDigest() {
        JSONObject json = baseManifest();
        JSONArray entries = json.getJSONArray("entries");
        entries.add(rewardEntry("SYNTH-REWARD-1", "37.47"));
        entries.add(a1Entry("SYNTH-A1-1", "10.00"));

        RestrictedBillCommitManifest.Manifest manifest =
                RestrictedBillCommitManifest.parse(json.toString(), LocalDateTime.now());

        assertEquals(2, manifest.entries.size());
        assertEquals(10L, manifest.entries.get(0).sourceBatchId);
        assertEquals(20L, manifest.entries.get(1).sourceBatchId);
        assertEquals(64, manifest.sha256.length());
        assertTrue(manifest.sha256.matches("[0-9a-f]{64}"));
    }

    @Test
    void rejectsUnknownFieldsSoTheyCannotEscapeTheDigest() {
        JSONObject json = baseManifest();
        json.set("unexpected", "value");
        json.getJSONArray("entries").add(a1Entry("SYNTH-A1-2", "10.00"));
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(json.toString(), LocalDateTime.now()));
    }

    @Test
    void rejectsExpiredOrTooLongApproval() {
        JSONObject expired = baseManifest();
        expired.set("expiresAt", LocalDateTime.now().minusMinutes(1).format(FMT));
        expired.getJSONArray("entries").add(a1Entry("SYNTH-A1-3", "10.00"));
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(expired.toString(), LocalDateTime.now()));

        JSONObject tooLong = baseManifest();
        tooLong.set("expiresAt", LocalDateTime.now().plusDays(8).format(FMT));
        tooLong.getJSONArray("entries").add(a1Entry("SYNTH-A1-4", "10.00"));
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(tooLong.toString(), LocalDateTime.now()));
    }

    @Test
    void a1ExistingSourceMustDifferAndRewardMustKeepOtherTypeAndTxn() {
        JSONObject sameSource = baseManifest();
        JSONObject a1 = a1Entry("SYNTH-A1-5", "10.00");
        a1.set("existingSourceRefHash", a1.getStr("sourceRefHash"));
        sameSource.getJSONArray("entries").add(a1);
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(sameSource.toString(), LocalDateTime.now()));

        JSONObject wrongSummary = baseManifest();
        JSONObject reward = rewardEntry("SYNTH-REWARD-2", "37.47");
        reward.set("expectedSummary", "活动奖励");
        wrongSummary.getJSONArray("entries").add(reward);
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(wrongSummary.toString(), LocalDateTime.now()));

        JSONObject missingTxn = baseManifest();
        JSONObject reward2 = rewardEntry("SYNTH-REWARD-3", "37.47");
        reward2.remove("sourceTxn");
        missingTxn.getJSONArray("entries").add(reward2);
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(missingTxn.toString(), LocalDateTime.now()));
    }

    @Test
    void rejectsDuplicateApprovedRow() {
        JSONObject json = baseManifest();
        json.getJSONArray("entries").add(a1Entry("SYNTH-A1-6", "10.00"));
        json.getJSONArray("entries").add(a1Entry("SYNTH-A1-6", "10.00"));
        assertThrows(ServiceException.class,
                () -> RestrictedBillCommitManifest.parse(json.toString(), LocalDateTime.now()));
    }

    private static JSONObject baseManifest() {
        JSONObject json = new JSONObject();
        json.set("ledgerId", "1001");
        json.set("tokenId", "2002");
        json.set("expiresAt", LocalDateTime.now().plusHours(1).format(FMT));
        json.set("requestKey", "restricted-synthetic-1");
        json.set("purpose", "restricted-synthetic");
        json.set("entries", new JSONArray());
        return json;
    }

    private static JSONObject a1Entry(String sourceRef, String amount) {
        JSONObject entry = new JSONObject();
        entry.set("kind", "A1");
        entry.set("sourceBatchId", "10");
        entry.set("sourceRequestKey", "structured-synthetic-1");
        entry.set("sourceRowNo", 1);
        entry.set("sourceRefHash", DigestUtil.sha256Hex("a1-new-" + sourceRef));
        entry.set("expectedSourceType", "LOCAL_STRUCTURED");
        entry.set("expectedSummary", "本地整理/SYNTH/支出");
        entry.set("expectedOccurredAt", "2026-11-20 10:00:00");
        entry.set("expectedDirection", 1);
        entry.set("expectedAmount", amount);
        entry.set("categoryId", "3003");
        entry.set("walletId", "4004");
        entry.set("existingBillId", "5005");
        entry.set("existingSourceRefHash", DigestUtil.sha256Hex("existing-different-" + sourceRef));
        return entry;
    }

    private static JSONObject rewardEntry(String txn, String amount) {
        JSONObject entry = new JSONObject();
        entry.set("kind", "REWARD");
        entry.set("sourceBatchId", "20");
        entry.set("sourceRowNo", 1);
        entry.set("sourceRefHash", DigestUtil.sha256Hex("ALIPAY_DETAIL|SYNTH|" + txn));
        entry.set("expectedSourceType", "ALIPAY_DETAIL");
        entry.set("expectedSummary", "其他");
        entry.set("expectedOccurredAt", "2026-11-21 12:00:00");
        entry.set("expectedDirection", 2);
        entry.set("expectedAmount", amount);
        entry.set("categoryId", "3003");
        entry.set("walletId", "4004");
        entry.set("sourceTxn", txn);
        return entry;
    }
}
