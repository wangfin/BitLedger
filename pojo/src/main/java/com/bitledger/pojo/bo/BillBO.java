package com.bitledger.pojo.bo;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;

/**
 * 收支账单 创建/修改 入参对象
 */
@Data
public class BillBO {

    /**
     * 账单编号（修改时必填）
     */
    private Long id;

    /**
     * 所属账本编号
     */
    @NotNull(message = "所属账本不能为空")
    private Long ledgerId;

    /**
     * 钱包编号（特殊类型时为关联钱包的参照主钱包）
     */
    @NotNull(message = "钱包不能为空")
    private Long walletId;

    /**
     * 关联钱包编号（type=3 转入 / type=4 应收款 / type=5,6 应付款，0=非特殊类型）
     */
    private Long fromWalletId;

    /**
     * 分类编号（type=3/4/5/6 不校验，特殊类型无分类）
     */
    private Long categoryId;

    /**
     * 类型（1支出 2收入）
     */
    @NotNull(message = "账单类型不能为空")
    private Integer type;

    /**
     * 金额
     */
    @NotNull(message = "金额不能为空")
    @DecimalMin(value = "0.01", message = "金额不能小于 0.01")
    private BigDecimal amount;

    /**
     * 账单时间
     * <p>兼容前端两种提交格式（秒精度）：
     * {@code yyyy-MM-dd'T'HH:mm:ss}（ISO 格式，编辑回填）与
     * {@code yyyy-MM-dd HH:mm:ss}（DateTimePicker 首次创建），
     * 并兼容 Jackson 自带 ISO 秒/毫秒/纳秒格式（长度变体），其余一律视为非法。
     */
    @NotNull(message = "账单时间不能为空")
    @JsonDeserialize(using = BillTimeDeserializer.class)
    private LocalDateTime billTime;

    /**
     * billTime 局部 Jackson 反序列化器（不改变任何全局配置与响应序列化格式）。
     * 接受且仅接受秒精度两种格式；必要时兼容 Jackson 自带 ISO 秒/毫秒/纳秒长度变体，
     * 但不会放宽为任意文本，非法日期仍由 Jackson 抛出（现有 400 路径）处理。
     */
    public static class BillTimeDeserializer extends JsonDeserializer<LocalDateTime> {

        /** 日期部分：严格日期校验（ResolverStyle.STRICT） */
        private static final DateTimeFormatter DATE_STRICT =
                DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
        /** 时间部分：秒精度严格校验 */
        private static final DateTimeFormatter TIME_SECONDS =
                DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

        /** 解析秒精度两种格式：yyyy-MM-dd HH:mm:ss 与 yyyy-MM-dd'T'HH:mm:ss */
        private static LocalDateTime parseDateTime(String text) throws DateTimeParseException {
            if (text == null) {
                throw new DateTimeParseException("时间为空", "", 0);
            }
            if (text.length() != 19) {
                throw new DateTimeParseException("时间长度不合法", text, 0);
            }
            // 格式检查：第 10 位只允许空格或 T；其余为数字或时间分隔符
            char sep = text.charAt(10);
            if (sep != ' ' && sep != 'T') {
                throw new DateTimeParseException("时间分隔符不合法", text, 10);
            }
            int endDate = text.indexOf('T');
            if (endDate < 0) {
                endDate = text.indexOf(' ');
            }
            if (endDate != 10) {
                throw new DateTimeParseException("日期与时间分隔错误", text, endDate);
            }
            return LocalDateTime.of(
                    java.time.LocalDate.parse(text.substring(0, 10), DATE_STRICT),
                    java.time.LocalTime.parse(text.substring(11, 19), TIME_SECONDS));
        }

        @Override
        public LocalDateTime deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            if (p.currentToken() != JsonToken.VALUE_STRING) {
                return (LocalDateTime) ctxt.handleWeirdStringValue(LocalDateTime.class, p.getText(),
                        "billTime 必须为字符串");
            }
            String text = p.getText().trim();
            if (text.isEmpty()) {
                return (LocalDateTime) ctxt.handleWeirdStringValue(LocalDateTime.class, text,
                        "账单时间不能为空");
            }
            // 秒精度两种格式：yyyy-MM-dd HH:mm:ss / yyyy-MM-dd'T'HH:mm:ss
            if (text.length() == 19) {
                try {
                    return parseDateTime(text);
                } catch (DateTimeParseException ignored) {
                    // 落空：尝试标准 ISO 长度变体或直接报错
                }
            }
            // 兼容 Jackson 自带 ISO 秒/毫秒/纳秒长度变体（仅 T 分隔，秒 + 可选 1~9 位小数）
            if (text.length() > 19 && text.charAt(10) == 'T' && text.substring(19).matches("\\.\\d{1,9}")) {
                try {
                    return LocalDateTime.parse(text);
                } catch (DateTimeParseException ignored) {
                    // 落空：走非法格式
                }
            }
            throw InvalidFormatException.from(p,
                    "billTime 仅支持 yyyy-MM-dd HH:mm:ss / yyyy-MM-dd'T'HH:mm:ss（秒精度）", text, LocalDateTime.class);
        }
    }

    /**
     * 备注
     */
    private String remark;

    /**
     * 标签编号集合（可空，单账单最多 5 个）
     */
    private List<Long> tagIds;

    /**
     * 周期记账规则编号（仅周期生成账单填充，可空）
     */
    private Long recurringRuleId;

    /**
     * 周期记账期次标识（如 2026-08 / 2026-W34，仅周期生成账单填充，可空）
     */
    private String recurringPeriod;

    /**
     * 不计入预算（0否 1是，null 表示否）
     */
    @Min(value = 0, message = "不计入预算仅支持 0/1")
    @Max(value = 1, message = "不计入预算仅支持 0/1")
    private Integer excludeFromBudget;

    /**
     * 不计入收支（0否 1是，null 表示否）
     */
    @Min(value = 0, message = "不计入收支仅支持 0/1")
    @Max(value = 1, message = "不计入收支仅支持 0/1")
    private Integer excludeFromStat;

    /**
     * 记录方式（1页面添加 2导入 3AI识图 4周期记账 5模板记账，默认 1）
     */
    @Min(value = 1, message = "记录方式不合法，仅支持 1-5")
    @Max(value = 5, message = "记录方式不合法，仅支持 1-5")
    private Integer sourceType;

}