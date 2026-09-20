package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 钱包资产汇总 出参对象
 */
@Data
public class WalletAssetSummaryVO {

    /**
     * 总资产
     */
    private BigDecimal totalAsset;

    /**
     * 负资产（总负债）
     */
    private BigDecimal totalDebt;

    /**
     * 净资产（总资产 - 总负债）
     */
    private BigDecimal netAsset;

    /**
     * 分组汇总列表（仅包含有钱包的组，按 group 升序）
     */
    private List<GroupItem> groups;

    /**
     * 分组汇总项
     */
    @Data
    public static class GroupItem {

        /**
         * 钱包分组
         */
        private Integer group;

        /**
         * 分组名称
         */
        private String groupName;

        /**
         * 该组余额合计
         */
        private BigDecimal subtotal;

        /**
         * 该组下的钱包列表
         */
        private List<WalletItem> wallets;
    }

    /**
     * 组内钱包项
     */
    @Data
    public static class WalletItem {

        /**
         * 钱包编号
         */
        private Long id;

        /**
         * 钱包名称
         */
        private String name;

        /**
         * 钱包类型
         */
        private Integer type;

        /**
         * 类型名称
         */
        private String typeName;

        /**
         * 图标
         */
        private String icon;

        /**
         * 余额
         */
        private BigDecimal balance;
    }

}