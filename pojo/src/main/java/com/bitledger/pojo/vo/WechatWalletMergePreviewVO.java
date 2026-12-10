package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 微信钱包一次性合并迁移的只读预览/执行前快照。
 * <p>只用于内部受控迁移入口；不作为公开 HTTP/MCP 出参。
 * <p>{@link #planSha256} 绑定当前库状态，执行时必须与已批准摘要完全一致（fail-closed）。
 */
@Data
public class WechatWalletMergePreviewVO {

    /**
     * 规范化预览文本的 SHA-256（执行前必须匹配）
     */
    private String planSha256;

    /**
     * 无阻断项，可执行
     */
    private boolean ready;

    /**
     * 阻断原因码（不含金额/账号/备注等私有内容）
     */
    private List<String> blockers = new ArrayList<>();

    /**
     * 四个账本的处理预览（固定顺序：日常、旅行、房车、投资）
     */
    private List<LedgerPreview> ledgers = new ArrayList<>();

    /**
     * 单账本处理预览
     */
    @Data
    public static class LedgerPreview {

        /**
         * 账本编号
         */
        private Long ledgerId;

        /**
         * 动作（MERGE 合并 / RENAME 改名 / VERIFY 只读核对）
         */
        private String action;

        /**
         * 旧钱包（MERGE）或待改名/核对钱包编号
         */
        private Long sourceWalletId;

        /**
         * 目标钱包编号（MERGE）
         */
        private Long targetWalletId;

        /**
         * 旧钱包名称
         */
        private String sourceName;

        /**
         * 目标钱包名称
         */
        private String targetName;

        /**
         * 旧钱包余额快照
         */
        private BigDecimal sourceBalance;

        /**
         * 目标钱包余额快照
         */
        private BigDecimal targetBalance;

        /**
         * 合并后目标余额（MERGE）或当前余额（RENAME/VERIFY）
         */
        private BigDecimal mergedBalance;

        /**
         * 旧钱包状态快照
         */
        private Integer sourceStatus;

        /**
         * 目标钱包状态快照
         */
        private Integer targetStatus;

        /**
         * 钱包类型（必须均为 13 微信）
         */
        private Integer walletType;

        /**
         * 钱包分组（必须均为 1 资金）
         */
        private Integer groupType;

        /**
         * 币种（合并两端必须一致）
         */
        private String currency;

        /**
         * 普通收支（type=1/2）主钱包引用数（含软删）
         */
        private int ordinaryCount;

        /**
         * 退款（type=7）主钱包引用数（含软删）
         */
        private int refundCount;

        /**
         * 转账主钱包端迁移数
         */
        private int transferMainLinkCount;

        /**
         * 转账关联钱包端迁移数
         */
        private int transferRelatedLinkCount;

        /**
         * 旧/目标钱包之间的真实历史转账保留数（不得编辑/删除）
         */
        private int transferSelfPairCount;

        /**
         * 债务账单主钱包迁移数（债务端口保持独立）
         */
        private int debtMainCount;

        /**
         * 有效周期规则切换数（软删规则保持原样）
         */
        private int recurringRuleCount;

        /**
         * 仍映射到旧钱包的活草稿行数（只列出，不静默改写）
         */
        private int liveDraftCount;

        /**
         * 迁移后仍保留的旧钱包引用数（应等于历史自划转数）
         */
        private int keptReferenceCount;

        /**
         * 旧钱包引用总数（迁移前快照，含软删）
         */
        private int totalReferenceCount;

        /**
         * 该账本当前启用状态的微信钱包编号（升序逗号分隔）
         */
        private String activeWechatWalletIds;

        /**
         * 钱包/账本/类型/分组/币种/状态是否安全
         */
        private boolean stateSafe;

        /**
         * 账单引用是否存在跨账本、自循环、错误端口或未知类型
         */
        private boolean journalSafe;
    }
}
