package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 多账本资产分组 出参对象
 *
 * <p>按账本分组返回当前钱包余额快照；不返回跨账本总资产/总负债/净资产。
 * 同名钱包按 ID 独立保留，不合并。单账本内币种一致且可确认时才给出该本合计；
 * 币种不一致或无法确认时该本 amountsAvailable=false，合计/小计为 null，钱包明细与
 * 实际币种仍保留。
 */
@Data
public class WalletAssetScopeVO {

    /**
     * 请求范围（ALL/SELECTED）
     */
    private String scope;

    /**
     * 当前快照标记（固定 true；本接口不表示统计区间期末余额）
     */
    private Boolean snapshot;

    /**
     * 实际参与查询的账本编号集合（wire 字符串）
     */
    private List<String> ledgerIds;

    /**
     * 按账本分组的资产快照
     */
    private List<LedgerItem> ledgers;

    /**
     * 单账本资产快照
     */
    @Data
    public static class LedgerItem {

        /**
         * 账本编号（wire 字符串）
         */
        private String ledgerId;

        /**
         * 账本名称
         */
        private String ledgerName;

        /**
         * 该本合计是否可用（false=币种不一致或无法确认，totals/subtotal 为 null）
         */
        private Boolean amountsAvailable;

        /**
         * 该本统一币种（可用且非空钱包时给出；无法确认/混合时为 null）
         */
        private String currency;

        /**
         * 该本钱包实际出现的币种列表（去重；null/空币种不加入，但会使 amountsAvailable=false）
         */
        private List<String> currencies;

        /**
         * 该本资产合计（amountsAvailable=false 时为 null）
         */
        private BigDecimal totalAsset;

        /**
         * 该本负债合计（amountsAvailable=false 时为 null）
         */
        private BigDecimal totalDebt;

        /**
         * 该本净资产（totalAsset - totalDebt；amountsAvailable=false 时为 null）
         */
        private BigDecimal netAsset;

        /**
         * 该本按现有资产分组口径的分组明细
         */
        private List<GroupItem> groups;
    }

    /**
     * 单账本内的钱包分组项
     */
    @Data
    public static class GroupItem {

        /**
         * 钱包分组（1资金 2信贷 3充值 4理财 5二手货物 6债务）
         */
        private Integer group;

        /**
         * 分组名称
         */
        private String groupName;

        /**
         * 分组余额小计（amountsAvailable=false 时为 null）
         */
        private BigDecimal subtotal;

        /**
         * 分组内钱包列表（同名钱包按 ID 独立保留）
         */
        private List<WalletItem> wallets;
    }

    /**
     * 钱包明细
     */
    @Data
    public static class WalletItem {

        /**
         * 钱包编号（wire 字符串）
         */
        private String id;

        /**
         * 钱包名称
         */
        private String name;

        /**
         * 钱包类型
         */
        private Integer type;

        /**
         * 钱包类型名称
         */
        private String typeName;

        /**
         * 钱包图标
         */
        private String icon;

        /**
         * 钱包余额（原始值；合计不可用时仍保留）
         */
        private BigDecimal balance;

        /**
         * 钱包实际币种（无法确认时为 null；合计不可用时仍保留）
         */
        private String currency;
    }
}
