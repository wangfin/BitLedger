package com.bitledger.pojo.bo;

import lombok.Data;

/**
 * 历史备注修复清单行（请求原样携带的字符串标识；严格校验与规范化由服务端完成）。
 * <p>{@link #remarkPresent} 区分「显式清空」与「字段缺失」：缺失一律拒绝，不把缺失当成空。
 */
@Data
public class BillRemarkRepairItemBO {

    /**
     * 批次编号（十进制字符串）
     */
    private String batchId;

    /**
     * 来源交易行号（十进制字符串，1 起）
     */
    private String rowNo;

    /**
     * 该来源已提交生成的账单编号（十进制字符串）
     */
    private String billId;

    /**
     * 完整来源指纹 SHA-256（小写十六进制）
     */
    private String sourceRefHash;

    /**
     * 新备注；空字符串表示用户明确清空原占位
     */
    private String remark;

    /**
     * 请求是否携带 remark 字段（false 表示缺失，服务端拒绝）
     */
    private boolean remarkPresent;
}
