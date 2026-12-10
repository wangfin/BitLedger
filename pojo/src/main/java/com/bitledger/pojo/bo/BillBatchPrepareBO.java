package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量账单 prepare 建议（仅允许分类/钱包映射）
 */
@Data
public class BillBatchPrepareBO {

    @NotNull(message = "批次编号不能为空")
    private Long batchId;

    @NotNull(message = "版本不能为空")
    private Integer expectedVersion;

    @Size(max = 64, message = "请求键不能超过 64 个字符")
    private String requestKey;

    @NotNull(message = "映射列表不能为空")
    @Size(max = 2000, message = "单次映射不能超过 2000 行")
    private List<Mapping> mappings;

    @Data
    public static class Mapping {

        @NotNull(message = "行号不能为空")
        private Integer rowNo;

        private Long categoryId;

        private Long walletId;
    }
}
