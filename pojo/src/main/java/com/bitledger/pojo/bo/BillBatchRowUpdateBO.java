package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 批量账单行 owner 修订
 */
@Data
public class BillBatchRowUpdateBO {

    @NotNull(message = "批次编号不能为空")
    private Long batchId;

    @NotNull(message = "行编号不能为空")
    private Long rowId;

    @NotNull(message = "版本不能为空")
    private Integer expectedVersion;

    private Long categoryId;

    private Long walletId;
}
