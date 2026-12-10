package com.bitledger.service;

/**
 * 批量账单来源类型常量（内部批次标记；与数据库 {@code bill_batch.source_type} 取值一致）。
 */
public final class BillBatchSourceType {

    /**
     * 一次性奖励许可派生草稿：只含许可选集，仅可经有效许可入账；
     * 旧 prepare/update/confirm/apply/来源核对不接管。
     */
    public static final String PERMIT_DERIVED = "PERMIT_DERIVED";

    private BillBatchSourceType() {
    }
}
