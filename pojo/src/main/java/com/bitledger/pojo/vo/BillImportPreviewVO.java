package com.bitledger.pojo.vo;

import lombok.Data;

import java.util.List;

/**
 * 账单 Excel 导入预览 出参对象
 */
@Data
public class BillImportPreviewVO {

    /**
     * 总行数（有效行 + 跳过行）
     */
    private Integer totalRows;

    /**
     * 可导入行数
     */
    private Integer validRows;

    /**
     * 跳过行数
     */
    private Integer skipRows;

    /**
     * 新建分类清单（当前账本私有分类，匹配不到的按行类型自动创建）
     */
    private List<CategoryCreateVO> privateCategories;

    /**
     * 新建钱包清单（当前账本匹配不到名称时自动创建）
     */
    private List<WalletCreateVO> privateWallets;

    /**
     * 错误行清单（行号 + 原因）
     */
    private List<RowErrorVO> errors;

    /**
     * 待新建分类 出参对象
     */
    @Data
    public static class CategoryCreateVO {

        /**
         * 分类名称
         */
        private String name;

        /**
         * 类型（1支出 2收入）
         */
        private Integer type;

        /**
         * 父分类名称（为空表示一级分类）
         */
        private String parentName;

    }

    /**
     * 待新建钱包 出参对象
     */
    @Data
    public static class WalletCreateVO {

        /**
         * 钱包名称
         */
        private String name;

    }

    /**
     * 错误行 出参对象
     */
    @Data
    public static class RowErrorVO {

        /**
         * 出错行号（从 1 开始）
         */
        private Integer row;

        /**
         * 出错原因
         */
        private String reason;

    }

}