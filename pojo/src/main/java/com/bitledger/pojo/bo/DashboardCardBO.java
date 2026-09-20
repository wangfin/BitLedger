package com.bitledger.pojo.bo;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 数据卡片启用状态 入参对象
 */
@Data
public class DashboardCardBO {

    /**
     * 账本编号
     */
    @NotNull(message = "账本编号不能为空")
    private Long ledgerId;

    /**
     * 卡片启用状态列表
     */
    private List<CardEnabled> items;

    /**
     * 单张卡片的启用状态
     */
    @Data
    public static class CardEnabled {
        private String cardCode;
        private Integer enabled;

        /**
         * 排序（越小越靠前，前端排序用）
         */
        private Integer sort;
    }
}
