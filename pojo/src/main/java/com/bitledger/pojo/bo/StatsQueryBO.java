package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 统计查询 入参对象
 */
@Data
public class StatsQueryBO {

    /**
     * 账本编号
     */
    @NotNull(message = "账本编号不能为空")
    private Long ledgerId;

    /**
     * 统计开始时间
     */
    @NotNull(message = "统计开始时间不能为空")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime billTimeStart;

    /**
     * 统计结束时间
     */
    @NotNull(message = "统计结束时间不能为空")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime billTimeEnd;

    /**
     * 类型（1支出 2收入）
     */
    private Integer type;

}