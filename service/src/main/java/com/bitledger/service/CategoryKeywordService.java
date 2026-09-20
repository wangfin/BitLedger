package com.bitledger.service;

import com.bitledger.pojo.Category;
import com.bitledger.pojo.CategoryKeyword;
import com.bitledger.pojo.bo.CategoryKeywordBO;
import com.bitledger.pojo.vo.CategoryKeywordVO;

import java.util.List;

/**
 * 分类关键词映射 Service
 */
public interface CategoryKeywordService {

    /**
     * 创建分类关键词规则
     *
     * @param categoryKeywordBO 入参
     * @return 新建规则编号
     */
    Long createCategoryKeyword(CategoryKeywordBO categoryKeywordBO);

    /**
     * 更新分类关键词规则
     *
     * @param categoryKeywordBO 入参（id 必填）
     */
    void updateCategoryKeyword(CategoryKeywordBO categoryKeywordBO);

    /**
     * 删除分类关键词规则
     *
     * @param id 规则编号
     */
    void deleteCategoryKeyword(Long id);

    /**
     * 获得某账本下的分类关键词规则列表（不分页，全量）
     *
     * @param ledgerId 账本编号
     * @return 规则列表（含分类名/类型）
     */
    List<CategoryKeywordVO> getCategoryKeywordList(Long ledgerId);

    /**
     * 按关键词匹配分类：大小写不敏感、子串匹配、sort+id 先命中先赢；
     * 命中规则但分类类型与账单类型不一致时跳过该规则继续匹配
     *
     * @param ledgerId 账本编号
     * @param remark   账单备注
     * @param billType 账单类型（1支出 2收入）
     * @return 命中分类；未命中返回 null
     */
    Category matchByKeyword(Long ledgerId, String remark, Integer billType);

}