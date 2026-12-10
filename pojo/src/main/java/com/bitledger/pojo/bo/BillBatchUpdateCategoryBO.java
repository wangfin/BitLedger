package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 收支账单 批量改分类 入参对象
 */
@Data
public class BillBatchUpdateCategoryBO {

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 待改分类账单编号列表（元素非空，单次最多 100；重复 ID 由 Service 整批业务拒绝）
     */
    @NotEmpty(message = "待改分类账单不能为空")
    @Size(max = 100, message = "批量改分类单次最多 100 条")
    private List<Long> billIds;

    /**
     * 目标分类编号（预置 ledgerId=0 或当前账本私有；未删除启用）
     */
    @NotNull(message = "目标分类不能为空")
    private Long categoryId;

}
