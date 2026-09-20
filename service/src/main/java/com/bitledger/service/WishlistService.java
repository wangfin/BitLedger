package com.bitledger.service;

import com.bitledger.pojo.bo.WishlistBO;
import com.bitledger.pojo.bo.WishlistSaveBO;
import com.bitledger.pojo.vo.WishlistVO;

import java.util.List;

/**
 * 愿望清单 Service
 */
public interface WishlistService {

    /**
     * 创建愿望
     *
     * @param bo 愿望创建入参
     * @return 新愿望编号
     */
    Long createWishlist(WishlistBO bo);

    /**
     * 更新愿望
     *
     * @param bo 愿望更新入参（id 必填）
     */
    void updateWishlist(WishlistBO bo);

    /**
     * 删除愿望
     *
     * @param id 愿望编号
     */
    void deleteWishlist(Long id);

    /**
     * 获得愿望
     *
     * @param id 愿望编号
     * @return 愿望 VO
     */
    WishlistVO getWishlist(Long id);

    /**
     * 获得某账本下愿望列表（不分页，全量）
     *
     * @param ledgerId 账本编号
     * @return 愿望列表（含进度计算字段）
     */
    List<WishlistVO> getWishlistList(Long ledgerId);

    /**
     * 存一笔/取一笔（正存负取，原子更新）
     *
     * @param bo 存/取入参
     */
    void saveWishlist(WishlistSaveBO bo);

}