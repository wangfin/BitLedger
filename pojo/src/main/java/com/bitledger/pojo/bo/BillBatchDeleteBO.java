package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 收支账单 批量删除 入参对象
 */
@Data
public class BillBatchDeleteBO {

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 待删除账单编号列表（元素非空，单次最多 100；重复 ID 由 Service 整批业务拒绝）
     */
    @NotEmpty(message = "待删除账单不能为空")
    @Size(max = 100, message = "批量删除单次最多 100 条")
    private List<Long> billIds;

}
