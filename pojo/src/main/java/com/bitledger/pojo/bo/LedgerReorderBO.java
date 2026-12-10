package com.bitledger.pojo.bo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 账本排序 入参对象
 */
@Data
public class LedgerReorderBO {

    /**
     * 客户端看到的启用账本排序快照（须包含当前用户全部启用账本）
     */
    @NotNull(message = "账本排序快照不能为空")
    @Valid
    private List<ExpectedSort> expected;

    /**
     * 目标账本顺序（须与快照中的账本编号组成完全一致）
     */
    @NotNull(message = "账本排序目标不能为空")
    private List<Long> order;

    /**
     * 启用账本排序快照项
     */
    @Data
    public static class ExpectedSort {

        /**
         * 账本编号
         */
        @NotNull(message = "账本编号不能为空")
        private Long id;

        /**
         * 客户端看到的排序值
         */
        @NotNull(message = "账本排序值不能为空")
        private Integer sort;

    }

}
