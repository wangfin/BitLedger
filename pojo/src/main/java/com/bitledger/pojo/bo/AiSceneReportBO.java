package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 多账本场景组合 入参对象
 * <p>金额/笔数/小计全部由后端统计层计算，AI 仅对已聚合数字做 3~5 句解释；
 * 不把账单明细发送给 AI，不持久化场景、不自动打标签。
 */
@Data
public class AiSceneReportBO {

    /**
     * 账本编号集合（去重后 1~10 个，全部须为当前用户账本；混入他人账本整体 403）
     * <p>去重后数量校验由 service 对 {@link #ledgerIds} 做（原始列表不做 max=10 提前限制，
     * 避免 11 个重复 ID 去重后本应合法却被原始数量拦截）
     */
    @NotNull(message = "账本编号不能为空")
    @Size(min = 1, message = "账本编号数量须在 1~10 个之间")
    private List<Long> ledgerIds;

    /**
     * 统计开始时间（含，左闭右开）
     */
    @NotNull(message = "开始时间不能为空")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime start;

    /**
     * 统计结束时间（不含，左闭右开；start &lt; end 且跨度最长 366 天）
     */
    @NotNull(message = "结束时间不能为空")
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime end;

    /**
     * 场景名称（可选，短文本，最长 50 字）
     */
    @Size(max = 50, message = "场景名称长度不能超过 50 字")
    private String sceneName;

    /**
     * 场景问题（可选，短文本，最长 200 字，供 AI 解释参考）
     */
    @Size(max = 200, message = "场景问题长度不能超过 200 字")
    private String question;

}
