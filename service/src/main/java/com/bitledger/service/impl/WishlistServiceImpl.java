package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.WishlistMapper;
import com.bitledger.pojo.Wishlist;
import com.bitledger.pojo.bo.WishlistBO;
import com.bitledger.pojo.bo.WishlistSaveBO;
import com.bitledger.pojo.vo.WishlistVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.WishlistService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * 愿望清单 Service 实现
 */
@Service
public class WishlistServiceImpl implements WishlistService {

    /**
     * 状态：进行中
     */
    private static final int STATUS_ONGOING = 0;

    @Resource
    private WishlistMapper wishlistMapper;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createWishlist(WishlistBO bo) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(bo.getLedgerId());
        // 校验同账本愿望名称唯一
        validateNameUnique(bo.getLedgerId(), bo.getName(), null);
        // 优先复用/恢复已逻辑删除的历史同名行（避免删除后无法重建），无则新插入
        Wishlist deleted = wishlistMapper.selectDeletedByLedgerName(bo.getLedgerId(), bo.getName());
        if (deleted != null) {
            deleted.setTargetAmount(bo.getTargetAmount());
            deleted.setSavedAmount(bo.getSavedAmount() == null ? BigDecimal.ZERO : bo.getSavedAmount());
            deleted.setDeadline(bo.getDeadline());
            deleted.setStatus(STATUS_ONGOING);
            deleted.setRemark(bo.getRemark());
            wishlistMapper.restoreById(deleted);
            return deleted.getId();
        }
        // 插入（savedAmount 默认 0）
        Wishlist wishlist = new Wishlist();
        wishlist.setLedgerId(bo.getLedgerId());
        wishlist.setName(bo.getName());
        wishlist.setTargetAmount(bo.getTargetAmount());
        wishlist.setSavedAmount(bo.getSavedAmount() == null ? BigDecimal.ZERO : bo.getSavedAmount());
        wishlist.setDeadline(bo.getDeadline());
        wishlist.setStatus(STATUS_ONGOING);
        wishlist.setRemark(bo.getRemark());
        wishlistMapper.insert(wishlist);
        return wishlist.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateWishlist(WishlistBO bo) {
        // 校验存在并取出原 ledgerId
        Wishlist wishlist = validateExists(bo.getId());
        // 校验账本归属（取实体原 ledgerId，防止篡改归属）
        ledgerService.validateLedgerOwner(wishlist.getLedgerId());
        // 校验同账本愿望名称唯一（排除自身）
        validateNameUnique(wishlist.getLedgerId(), bo.getName(), bo.getId());
        // 更新（保留原 ledgerId）
        Wishlist update = new Wishlist();
        update.setId(bo.getId());
        update.setName(bo.getName());
        update.setTargetAmount(bo.getTargetAmount());
        update.setDeadline(bo.getDeadline());
        update.setRemark(bo.getRemark());
        wishlistMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteWishlist(Long id) {
        // 先查出愿望以校验归属（需要 ledgerId）
        Wishlist wishlist = wishlistMapper.selectById(id);
        if (wishlist == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WISHLIST_NOT_EXISTS);
        }
        // 校验账本归属
        ledgerService.validateLedgerOwner(wishlist.getLedgerId());
        // 逻辑删
        wishlistMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WishlistVO getWishlist(Long id) {
        Wishlist wishlist = validateExists(id);
        // 校验账本归属
        ledgerService.validateLedgerOwner(wishlist.getLedgerId());
        return toVO(wishlist);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<WishlistVO> getWishlistList(Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        List<Wishlist> list = wishlistMapper.selectList(
                new LambdaQueryWrapperX<Wishlist>()
                        .eq(Wishlist::getLedgerId, ledgerId)
                        .orderByDesc(Wishlist::getId));
        List<WishlistVO> result = new ArrayList<>();
        for (Wishlist w : list) {
            result.add(toVO(w));
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void saveWishlist(WishlistSaveBO bo) {
        // 校验账本归属
        Wishlist wishlist = wishlistMapper.selectById(bo.getId());
        if (wishlist == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WISHLIST_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(wishlist.getLedgerId());
        // 原子更新已存金额；影响行数 0 表示金额不足（取款）
        int rows = wishlistMapper.addSavedAmount(bo.getId(), bo.getAmount());
        if (rows == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WISHLIST_SAVED_INSUFFICIENT);
        }
    }

    /**
     * 校验愿望存在并返回
     */
    private Wishlist validateExists(Long id) {
        Wishlist wishlist = wishlistMapper.selectById(id);
        if (wishlist == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WISHLIST_NOT_EXISTS);
        }
        return wishlist;
    }

    /**
     * 校验同账本愿望名称唯一；excludeId 用于修改时排除自身
     */
    private void validateNameUnique(Long ledgerId, String name, Long excludeId) {
        if (StrUtil.isBlank(name)) {
            return;
        }
        Wishlist wishlist = wishlistMapper.selectOne(new LambdaQueryWrapperX<Wishlist>()
                .eq(Wishlist::getLedgerId, ledgerId)
                .eq(Wishlist::getName, name)
                .ne(excludeId != null, Wishlist::getId, excludeId));
        if (wishlist != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WISHLIST_NAME_EXISTS);
        }
    }

    /**
     * 实体转 VO，并计算进度字段（仿 BudgetServiceImpl.buildProgressVO）
     */
    private WishlistVO toVO(Wishlist wishlist) {
        BigDecimal targetAmount = wishlist.getTargetAmount() == null ? BigDecimal.ZERO : wishlist.getTargetAmount();
        BigDecimal savedAmount = wishlist.getSavedAmount() == null ? BigDecimal.ZERO : wishlist.getSavedAmount();
        // 剩余 = 目标 - 已存（可为负=超存）；目标金额防御 0 兜底
        BigDecimal remainAmount = targetAmount.subtract(savedAmount);
        // 比例 = saved / target，scale 4 HALF_UP；target 恒>0，防御 0 兜底
        BigDecimal ratio = targetAmount.compareTo(BigDecimal.ZERO) > 0
                ? savedAmount.divide(targetAmount, 4, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        boolean completed = savedAmount.compareTo(targetAmount) >= 0;

        WishlistVO vo = new WishlistVO();
        vo.setId(wishlist.getId());
        vo.setLedgerId(wishlist.getLedgerId());
        vo.setName(wishlist.getName());
        vo.setTargetAmount(targetAmount);
        vo.setSavedAmount(savedAmount);
        vo.setDeadline(wishlist.getDeadline());
        // status 由持久层 SQL 维护（>=target 自动置 1）；此处按实体状态返回
        vo.setStatus(wishlist.getStatus());
        vo.setRemark(wishlist.getRemark());
        vo.setCreateTime(wishlist.getCreateTime());
        vo.setRatio(ratio);
        vo.setRemainAmount(remainAmount);
        vo.setCompleted(completed);
        return vo;
    }

}