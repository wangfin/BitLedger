package com.bitledger.service;

import com.bitledger.pojo.Tag;
import com.bitledger.pojo.bo.TagBO;
import com.bitledger.pojo.vo.TagVO;

import java.util.List;
import java.util.Map;

/**
 * 标签 Service
 */
public interface TagService {

    /**
     * 创建标签
     *
     * @param tagBO 标签创建入参
     * @return 新建标签编号
     */
    Long createTag(TagBO tagBO);

    /**
     * 更新标签
     *
     * @param tagBO 标签更新入参（id 必填）
     */
    void updateTag(TagBO tagBO);

    /**
     * 删除标签（级联逻辑删除该标签与账单的关联，账单保留仅摘标签）
     *
     * @param id 标签编号
     */
    void deleteTag(Long id);

    /**
     * 获得标签
     *
     * @param id 标签编号
     * @return 标签实体
     */
    Tag getTag(Long id);

    /**
     * 获得某账本下的标签列表（不分页，全量）
     *
     * @param ledgerId 账本编号
     * @return 标签列表
     */
    List<Tag> getTagList(Long ledgerId);

    /**
     * 按账单编号批量查询标签映射（含已逻辑删除关联的过滤，供账单组装 tags）
     *
     * @param billIds 账单编号集合
     * @return billId -> 标签列表
     */
    Map<Long, List<TagVO>> listByBillIds(List<Long> billIds);

}