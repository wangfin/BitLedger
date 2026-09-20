package com.bitledger.pojo.bo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 账单净化 批量确认写入 入参对象
 */
@Data
public class BillPurifyBatchBO {

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 确认条目列表（用户勾选确认后的最终结果）
     */
    @NotEmpty(message = "确认条目不能为空")
    @Size(max = 500, message = "单次最多确认 500 条")
    @Valid
    private List<Item> items;

    /**
     * 确认条目
     */
    @Data
    public static class Item {
        /**
         * 账单编号
         */
        @NotNull(message = "账单编号不能为空")
        private Long billId;
        /**
         * 最终值（1=不计入收支，0=正常计入）
         */
        @NotNull(message = "净化值不能为空")
        @Min(value = 0, message = "净化值仅支持 0/1")
        @Max(value = 1, message = "净化值仅支持 0/1")
        private Integer excludeFromStat;
    }
}
