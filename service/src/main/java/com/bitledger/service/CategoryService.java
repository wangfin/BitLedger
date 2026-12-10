package com.bitledger.service;

import com.bitledger.pojo.Category;
import com.bitledger.pojo.bo.CategoryBO;
import com.bitledger.pojo.bo.CategoryPageBO;
import com.bitledger.utils.PageResult;

import java.util.List;

/**
 * 收支分类 Service
 */
public interface CategoryService {

    /**
     * 创建分类
     *
     * @param categoryBO 分类创建入参
     * @return 新建分类的编号
     */
    Long createCategory(CategoryBO categoryBO);

    /**
     * 更新分类
     *
     * @param categoryBO 分类更新入参（id 必填）
     */
    void updateCategory(CategoryBO categoryBO);

    /**
     * 删除分类
     *
     * @param id 分类编号
     */
    void deleteCategory(Long id);

    /**
     * 获得分类
     *
     * @param id 分类编号
     * @return 分类实体，不存在时返回 null
     */
    Category getCategory(Long id);

    /**
     * 获得分类分页
     *
     * @param pageBO 分类分页查询入参
     * @return 分类分页结果
     */
    PageResult<Category> getCategoryPage(CategoryPageBO pageBO);

    /**
     * 获得分类列表（预置分类 ledgerId=0 + 已校验归属的当前账本私有分类）
     *
     * @param ledgerId 账本编号（必填）
     * @return 分类列表
     */
    List<Category> getCategoryList(Long ledgerId);

}