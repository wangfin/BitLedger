package com.bitledger.pojo.bo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 本地整理结构化普通人民币收支直接入账入参。
 * <p>只接受明确的收入/支出行；退款、划转、借贷、理财、充值提现、红包、外币等非普通行不在此入口。
 * 金额、时间、方向、来源身份由调用方结构化提交，服务端校验后写入；不接受文件或草稿先行步骤。
 */
@Data
public class StructuredBillSubmitBO {

    /**
     * 目标账本（须在 Token 授权范围内）
     */
    private Long ledgerId;

    /**
     * 幂等请求键（1~64；同键同载荷返回原回执，异载荷拒绝）
     */
    private String requestKey;

    /**
     * 稳定来源平台标识（如 ALIPAY/WECHAT/BANK/CASH；只作本地整理命名空间，不代表银行认证）
     */
    private String sourcePlatform;

    /**
     * 稳定来源账户命名空间（脱敏标识或摘要，不是完整账号）
     */
    private String sourceAccountRef;

    /**
     * 结构化记录（1~200）
     */
    private List<Item> rows;

    @Data
    public static class Item {

        /**
         * 交易时间（项目 LocalDateTime）
         */
        private LocalDateTime occurredAt;

        /**
         * 正数金额（最多 2 位小数，<= decimal(15,2)）
         */
        private BigDecimal amount;

        /**
         * 方向（1支出 2收入；仅普通收支）
         */
        private Integer direction;

        /**
         * 币种（仅 CNY）
         */
        private String currency;

        private Long categoryId;

        private Long walletId;

        /**
         * 稳定来源交易身份（脱敏摘要/稳定标识；服务端只存哈希，不回传）
         */
        private String sourceRef;

        /**
         * 可选私有备注（<=255；随账单写入，不回传/不日志）
         */
        private String remark;
    }
}
