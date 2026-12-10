package com.bitledger.pojo.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 历史备注修复短回执：只给计数与行号/状态，不回备注内容、不回收款方、账号或交易标识。
 */
@Data
public class BillRemarkRepairReceiptVO {

    /**
     * 账本编号（字符串）
     */
    private String ledgerId;

    /**
     * 本次用途标识（仅审计标签）
     */
    private String purpose;

    /**
     * 服务端重算的规范化清单 SHA-256
     */
    private String manifestSha256;

    /**
     * 清单总行数
     */
    private int total;

    /**
     * 实际条件更新成功行数
     */
    private int changed;

    /**
     * 无需写入（现值已等于目标值，重试幂等）
     */
    private int skipped;

    /**
     * 保留未动（人工改写/已删除/缺失/来源不符/并发变化）
     */
    private int conflicts;

    /**
     * 逐行短结果（批次编号 + 行号 + 状态 + 原因码）
     */
    private List<Row> rows = new ArrayList<>();

    /**
     * 单行短结果
     */
    @Data
    public static class Row {

        /**
         * 批次编号（字符串）
         */
        private String batchId;

        /**
         * 来源交易行号
         */
        private Integer rowNo;

        /**
         * changed / skipped / conflict
         */
        private String status;

        /**
         * 原因码（不包含任何私密文本）
         */
        private String reason;
    }
}
