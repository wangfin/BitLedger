package com.bitledger.pojo.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI 截图识别结果 出参对象
 */
@Data
public class AiOcrResultVO {

    /** 识别是否成功 */
    private Boolean success;

    /** 类型（1支出 2收入），识别不出为空 */
    private Integer type;

    /** 金额，识别不出为空 */
    private BigDecimal amount;

    /** 账单时间（yyyy-MM-dd HH:mm:ss），识别不出为空 */
    private LocalDateTime billTime;

    /** 商户/交易对方 */
    private String merchant;

    /** 备注（含商户） */
    private String remark;

    /** 分类猜测名（如"餐饮"），可空，前端据此预选分类 */
    private String categoryGuess;
}
