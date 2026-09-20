package com.bitledger.utils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;

/**
 * 时间工具类，基于 Java 8 time，用于 {@link LocalDateTime} 日 / 月范围的起止计算
 */
public class LocalDateTimeUtils {

    private LocalDateTimeUtils() {
    }

    /**
     * 获得指定时间所在日期的开始时间（当日 00:00:00）
     *
     * @param time 时间
     * @return 当日开始时间；时间为空时返回 {@code null}
     */
    public static LocalDateTime getDayBeginTime(LocalDateTime time) {
        return time == null ? null : time.toLocalDate().atStartOfDay();
    }

    /**
     * 获得指定时间所在日期的结束时间（当日 23:59:59.999999999）
     *
     * @param time 时间
     * @return 当日结束时间；时间为空时返回 {@code null}
     */
    public static LocalDateTime getDayEndTime(LocalDateTime time) {
        return time == null ? null : time.toLocalDate().atTime(LocalTime.MAX);
    }

    /**
     * 获得指定日期所在月份的日期时间闭区间 [月初 00:00:00, 月末最后时刻]
     *
     * @param date 日期
     * @return 当月闭区间；日期为空时返回 {@code null}
     */
    public static LocalDateTime[] getMonthDateTimeRange(LocalDate date) {
        if (date == null) {
            return null;
        }
        LocalDate monthBeginDate = date.with(TemporalAdjusters.firstDayOfMonth());
        LocalDate monthEndDate = date.with(TemporalAdjusters.lastDayOfMonth());
        return new LocalDateTime[]{monthBeginDate.atStartOfDay(), monthEndDate.atTime(LocalTime.MAX)};
    }

}