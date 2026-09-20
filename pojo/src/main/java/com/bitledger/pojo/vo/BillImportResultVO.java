package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 账单 Excel 导入结果 出参对象
 */
@Data
public class BillImportResultVO {

    /**
     * 成功导入行数
     */
    private Integer success;

    /**
     * 失败行数
     */
    private Integer failed;

    /**
     * 跳过行数（指纹去重或解析跳过）
     */
    private Integer skipped;

    /**
     * 新建分类数
     */
    private Integer newCategories;

    /**
     * 新建钱包数
     */
    private Integer newWallets;

}