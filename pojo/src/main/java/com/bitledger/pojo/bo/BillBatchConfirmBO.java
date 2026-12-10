package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量账单 owner 确认
 */
@Data
public class BillBatchConfirmBO {

    @NotNull(message = "批次编号不能为空")
    private Long batchId;

    @NotNull(message = "版本不能为空")
    private Integer expectedVersion;

    @NotBlank(message = "内容摘要不能为空")
    private String contentHash;

    /**
     * 本人明确勾选“记为对外支出”的微信转账行；只能来自当前批次已选分类/钱包的行。
     * 不传时仍只确认原 ready 行，旧调用语义不变。
     */
    @Size(max = 2000, message = "对外支出确认不能超过 2000 行")
    private List<BillBatchApplyBO.Item> externalExpenseRows;

    /**
     * 本人明确选择具体钱包的行（含同轨多钱包歧义）；与 externalExpenseRows 不重叠。
     */
    @Size(max = 2000, message = "钱包确认不能超过 2000 行")
    private List<BillBatchApplyBO.Item> confirmedWalletRows;
}
