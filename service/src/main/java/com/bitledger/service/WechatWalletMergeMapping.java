package com.bitledger.service;

import java.util.Objects;

/**
 * 微信钱包合并方案的服务端唯一映射：仅两个已批准账本的「旧钱包 → 目标钱包」。
 * <p>该映射不是通用钱包合并能力，只用于：
 * <ul>
 *   <li>识别已归档旧钱包，阻止重新写入、重新启用、改名或删除；</li>
 *   <li>让 Excel 对新目标钱包同时用旧 ID / 目标 ID 两套既有指纹查重。</li>
 * </ul>
 * <p>旧钱包在迁移前仍为启用状态时不视为归档，保持原有行为；其它停用钱包完全不受本映射影响。
 */
public final class WechatWalletMergeMapping {

    /**
     * 日常账本
     */
    public static final long DAILY_LEDGER_ID = 2092527586858618882L;
    /**
     * 日常旧微信钱包
     */
    public static final long DAILY_SOURCE_WALLET_ID = 2092527587194163240L;
    /**
     * 日常目标微信钱包
     */
    public static final long DAILY_TARGET_WALLET_ID = 2092527587194163241L;

    /**
     * 旅行账本
     */
    public static final long TRAVEL_LEDGER_ID = 2092527586858618885L;
    /**
     * 旅行旧微信钱包
     */
    public static final long TRAVEL_SOURCE_WALLET_ID = 2092527587194163225L;
    /**
     * 旅行目标微信钱包
     */
    public static final long TRAVEL_TARGET_WALLET_ID = 2092527587194163226L;

    /**
     * 方案使用的旧钱包名称（房车改名与投资核对不在本映射内）
     */
    public static final String SOURCE_WALLET_NAME = "微信";

    private WechatWalletMergeMapping() {
    }

    /**
     * 是否为两个批准旧钱包之一（不看状态）。
     */
    public static boolean isSourceId(Long ledgerId, Long walletId) {
        return (Objects.equals(ledgerId, DAILY_LEDGER_ID) && Objects.equals(walletId, DAILY_SOURCE_WALLET_ID))
                || (Objects.equals(ledgerId, TRAVEL_LEDGER_ID) && Objects.equals(walletId, TRAVEL_SOURCE_WALLET_ID));
    }

    /**
     * 是否为两个批准目标钱包之一（不看状态）。
     */
    public static boolean isTargetId(Long ledgerId, Long walletId) {
        return (Objects.equals(ledgerId, DAILY_LEDGER_ID) && Objects.equals(walletId, DAILY_TARGET_WALLET_ID))
                || (Objects.equals(ledgerId, TRAVEL_LEDGER_ID) && Objects.equals(walletId, TRAVEL_TARGET_WALLET_ID));
    }

    /**
     * 旧钱包已迁移/停用后才视为归档；迁移前仍启用的旧钱包不得被锁住。
     */
    public static boolean isArchivedSource(Long ledgerId, Long walletId, Integer status) {
        return status != null && status != 0 && isSourceId(ledgerId, walletId);
    }

    /**
     * 旧钱包对应的目标钱包；不是旧钱包时返回 null。
     */
    public static Long targetIdForSource(Long ledgerId, Long sourceId) {
        if (Objects.equals(ledgerId, DAILY_LEDGER_ID) && Objects.equals(sourceId, DAILY_SOURCE_WALLET_ID)) {
            return DAILY_TARGET_WALLET_ID;
        }
        if (Objects.equals(ledgerId, TRAVEL_LEDGER_ID) && Objects.equals(sourceId, TRAVEL_SOURCE_WALLET_ID)) {
            return TRAVEL_TARGET_WALLET_ID;
        }
        return null;
    }

    /**
     * 同一合并对中的另一端（旧↔目标）；不是该对该账本钱包时返回 null。
     */
    public static Long counterpartId(Long ledgerId, Long walletId) {
        if (Objects.equals(ledgerId, DAILY_LEDGER_ID)) {
            if (Objects.equals(walletId, DAILY_SOURCE_WALLET_ID)) {
                return DAILY_TARGET_WALLET_ID;
            }
            if (Objects.equals(walletId, DAILY_TARGET_WALLET_ID)) {
                return DAILY_SOURCE_WALLET_ID;
            }
        }
        if (Objects.equals(ledgerId, TRAVEL_LEDGER_ID)) {
            if (Objects.equals(walletId, TRAVEL_SOURCE_WALLET_ID)) {
                return TRAVEL_TARGET_WALLET_ID;
            }
            if (Objects.equals(walletId, TRAVEL_TARGET_WALLET_ID)) {
                return TRAVEL_SOURCE_WALLET_ID;
            }
        }
        return null;
    }

    /**
     * 旧钱包别名是否属于已批准的两个账本（用于阻止重新创建旧别名绕路）。
     */
    public static boolean isSourceAlias(Long ledgerId, String name) {
        return SOURCE_WALLET_NAME.equals(name)
                && (Objects.equals(ledgerId, DAILY_LEDGER_ID) || Objects.equals(ledgerId, TRAVEL_LEDGER_ID));
    }

    /**
     * 该账本的批准旧钱包编号；不是两个批准账本时返回 null。
     */
    public static Long sourceIdForLedger(Long ledgerId) {
        if (Objects.equals(ledgerId, DAILY_LEDGER_ID)) {
            return DAILY_SOURCE_WALLET_ID;
        }
        if (Objects.equals(ledgerId, TRAVEL_LEDGER_ID)) {
            return TRAVEL_SOURCE_WALLET_ID;
        }
        return null;
    }
}
