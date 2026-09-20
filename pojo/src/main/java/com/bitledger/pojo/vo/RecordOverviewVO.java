package com.bitledger.pojo.vo;

import lombok.Data;

/**
 * 记账概览 出参对象
 */
@Data
public class RecordOverviewVO {

    /**
     * 账单总条数（当前用户所有账本）
     */
    private Integer totalBillCount;

    /**
     * 坚持记账天数（首笔账单日期至今，无账单时为 0）
     */
    private Integer recordDays;
}