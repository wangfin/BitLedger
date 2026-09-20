package com.bitledger.service;

import com.bitledger.pojo.bo.DashboardCardBO;
import com.bitledger.pojo.vo.DashboardCardVO;
import com.bitledger.pojo.vo.dashboard.DashboardBundleVO;

import java.util.List;

/**
 * 首页数据小卡片 Service
 */
public interface DashboardService {

    /**
     * 获取 dashboard 配置（15 张卡，含启用状态和真实数据）
     *
     * @param ledgerId 账本编号
     * @return dashboard 数据聚合
     */
    DashboardBundleVO getBundle(Long ledgerId);

    /**
     * 批量启用/禁用卡片
     *
     * @param bo 启用状态入参
     */
    void updateEnabled(DashboardCardBO bo);

    /**
     * 列出 15 张卡（管理页用）
     *
     * @param ledgerId 账本编号
     * @return 卡片列表
     */
    List<DashboardCardVO> listAllCards(Long ledgerId);

    /**
     * 列出全部已知卡片编码（含真实与占位卡），用于备份导入的已知 code 校验
     *
     * @return 全部卡片编码列表
     */
    List<String> listKnownCardCodes();

    /**
     * 按 cardCode 将卡片配置合并到指定用户（用户级；存在则覆盖 enabled/sort，不存在则插入）
     *
     * @param userId   用户编号
     * @param cardCode 卡片编码（须为已知 code）
     * @param enabled  是否启用（0否 1是）
     * @param sort     排序
     */
    void mergeCardConfig(Long userId, String cardCode, int enabled, int sort);
}
