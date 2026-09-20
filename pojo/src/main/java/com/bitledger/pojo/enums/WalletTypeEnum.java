package com.bitledger.pojo.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.util.Arrays;

/**
 * 钱包类型枚举
 *
 * 编码规则：两位编码 = 分组 * 10 + 序号
 * 其中个位/十位用于推导分组：group = code / 10
 */
@Getter
@AllArgsConstructor
public enum WalletTypeEnum {

    // ========== 资金（分组 1） ==========
    CASH(11, 1, "现金"),
    ALIPAY(12, 1, "支付宝"),
    WECHAT(13, 1, "微信"),
    BANK_CARD(14, 1, "银行卡"),
    QQ_WALLET(15, 1, "QQ钱包"),
    JD_FINANCE(16, 1, "京东金融"),
    FUND_CUSTOM(19, 1, "自定义"),

    // ========== 信贷（分组 2） ==========
    CREDIT_CARD(21, 2, "信用卡"),
    HUABEI(22, 2, "花呗"),
    BAITIAO(23, 2, "白条"),
    CREDIT_CUSTOM(29, 2, "自定义"),

    // ========== 充值（分组 3） ==========
    MEMBER_CARD(31, 3, "会员卡"),
    BUS_CARD(32, 3, "公交卡"),
    MEAL_CARD(33, 3, "饭卡"),
    DEPOSIT(34, 3, "押金"),
    RECHARGE_CUSTOM(39, 3, "自定义"),

    // ========== 理财（分组 4） ==========
    FUND(41, 4, "基金"),
    STOCK(42, 4, "股票"),
    INSURANCE(43, 4, "保险"),
    CRYPTO(44, 4, "虚拟货币"),
    INVEST_CUSTOM(49, 4, "自定义"),

    // ========== 二手货物（分组 5） ==========
    HOUSE(51, 5, "房子"),
    CAR(52, 5, "车子"),
    GOODS_CUSTOM(59, 5, "自定义"),

    // ========== 债务（分组 6） ==========
    DEBT_PAYABLE(61, 6, "应付款"),
    DEBT_RECEIVABLE(62, 6, "应收款"),
    DEBT_REIMBURSEMENT(63, 6, "报销账户");

    /**
     * 钱包类型编码
     */
    private final Integer code;
    /**
     * 钱包分组
     */
    private final Integer group;
    /**
     * 类型名称
     */
    private final String name;

    /**
     * 按编码取枚举；不存在时返回 null
     */
    public static WalletTypeEnum getByCode(Integer code) {
        if (code == null) {
            return null;
        }
        return Arrays.stream(values()).filter(item -> item.getCode().equals(code)).findFirst().orElse(null);
    }

    /**
     * 按编码推导分组（code / 10 整除结果）
     */
    public static Integer getGroupByCode(Integer code) {
        if (code == null) {
            return null;
        }
        return code / 10;
    }

    /**
     * 判断编码是否合法
     */
    public static boolean isValid(Integer code) {
        return getByCode(code) != null;
    }

}