package com.bitledger.pojo.bo;

import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 账单 Excel 导出 查询入参对象
 */
@Data
public class BillExportQueryBO {

    /**
     * 账单时间开始（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime billTimeStart;

    /**
     * 账单时间结束（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime billTimeEnd;

}