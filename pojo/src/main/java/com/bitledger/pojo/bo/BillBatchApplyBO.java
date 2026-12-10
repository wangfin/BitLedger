package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量账单精确选集快速入账（只接受行号、分类/钱包与例外选择；金额/时间/方向/来源由批次决定）。
 */
@Data
public class BillBatchApplyBO {

    @NotNull(message = "批次编号不能为空")
    private Long batchId;

    @NotNull(message = "版本不能为空")
    private Integer expectedVersion;

    @NotNull(message = "内容摘要不能为空")
    private String contentHash;

    @NotNull(message = "请求键不能为空")
    @Size(max = 64, message = "请求键不能超过 64 个字符")
    private String requestKey;

    @NotNull(message = "选集不能为空")
    @Size(max = 2000, message = "单次选集不能超过 2000 行")
    private List<Item> rows;

    /**
     * 本人明确确认“记为对外支出”的微信转账行；仅这些行可绕过同轨多钱包歧义。
     * 旧请求不传时保持原严格规则；服务端仍复核客观来源条件、钱包归属/状态/轨道。
     */
    @Size(max = 2000, message = "对外支出确认不能超过 2000 行")
    private List<Item> externalExpenseRows;

    /**
     * 本人明确选择具体钱包的行（含同轨多钱包歧义）；仅这些行可绕过同轨多钱包硬拦。
     */
    @Size(max = 2000, message = "钱包确认不能超过 2000 行")
    private List<Item> confirmedWalletRows;

    /**
     * 是否允许 UNKNOWN_TYPE 例外行；只由 MCP 外层按当前授权/开关设置，不接受模型传入。
     */
    private Boolean allowUnknownTypeException;

    /**
     * 一次性许可绑定的 Token 编号；只由 MCP 外层按当前授权设置，不接受模型传入。
     * <p>非空表示本次请求仅可按该许可的派生草稿与选集入账。
     */
    private Long permitTokenId;

    @Data
    public static class Item {

        @NotNull(message = "行号不能为空")
        private Integer rowNo;

        private Long categoryId;

        private Long walletId;

        /**
         * 例外明确选择：CASH_REWARD / SUBSCRIPTION；普通行留空。
         */
        private String exception;
    }
}
