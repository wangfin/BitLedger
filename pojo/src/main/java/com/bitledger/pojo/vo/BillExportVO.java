package com.bitledger.pojo.vo;

import cn.idev.excel.annotation.ExcelIgnore;
import cn.idev.excel.annotation.ExcelProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 收支账单 Excel 导出 行出参对象
 */
@Data
public class BillExportVO {

    /**
     * 账单编号
     */
    @ExcelIgnore
    private Long id;

    /**
     * 账单时间
     */
    @ExcelProperty(value = "账单时间", order = 0)
    private LocalDateTime billTime;

    /**
     * 类型（1支出 2收入）
     */
    @ExcelIgnore
    private Integer type;

    /**
     * 类型中文文本（导出展示：支出/收入）
     */
    @ExcelProperty(value = "类型", order = 1)
    private String typeText;

    /**
     * 金额
     */
    @ExcelProperty(value = "金额", order = 4)
    private BigDecimal amount;

    /**
     * 分类名称
     */
    @ExcelProperty(value = "分类", order = 2)
    private String categoryName;

    /**
     * 钱包名称
     */
    @ExcelProperty(value = "钱包", order = 3)
    private String walletName;

    /**
     * 备注
     */
    @ExcelProperty(value = "备注", order = 5)
    private String remark;

}