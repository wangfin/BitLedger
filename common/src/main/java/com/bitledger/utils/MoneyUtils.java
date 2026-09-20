package com.bitledger.utils;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 金额工具类，金额运算后统一四舍五入到 2 位小数
 */
public class MoneyUtils {

    /**
     * 金额保留的小数位数
     */
    private static final int PRICE_SCALE = 2;

    private MoneyUtils() {
    }

    /**
     * 金额四舍五入到 2 位小数，金额为空时按 0 处理
     *
     * @param price 金额
     * @return 格式化后的金额
     */
    public static BigDecimal priceScale(BigDecimal price) {
        return (price == null ? BigDecimal.ZERO : price).setScale(PRICE_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 金额相加后四舍五入到 2 位小数
     *
     * @param price1 金额 1
     * @param price2 金额 2
     * @return 相加结果
     */
    public static BigDecimal priceAdd(BigDecimal price1, BigDecimal price2) {
        return priceScale((price1 == null ? BigDecimal.ZERO : price1)
                .add(price2 == null ? BigDecimal.ZERO : price2));
    }

    /**
     * 金额相减后四舍五入到 2 位小数
     *
     * @param price1 被减金额
     * @param price2 减金额
     * @return 相减结果
     */
    public static BigDecimal priceSubtract(BigDecimal price1, BigDecimal price2) {
        return priceScale((price1 == null ? BigDecimal.ZERO : price1)
                .subtract(price2 == null ? BigDecimal.ZERO : price2));
    }

    /**
     * 金额相除后四舍五入到 2 位小数
     *
     * @param price 被除数金额
     * @param divisor 除数
     * @return 相除结果；被除数或除数为空时按 0 处理
     */
    public static BigDecimal priceDivide(BigDecimal price, BigDecimal divisor) {
        if (price == null || divisor == null) {
            return priceScale(BigDecimal.ZERO);
        }
        return priceScale(price.divide(divisor, PRICE_SCALE, RoundingMode.HALF_UP));
    }

}