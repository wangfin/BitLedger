package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.pojo.enums.WalletTypeEnum;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.WalletService;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 钱包 Service 实现
 */
@Service
public class WalletServiceImpl implements WalletService {

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createWallet(WalletBO walletBO) {
        // 校验所属账本存在且归属当前用户
        validateLedgerExists(walletBO.getLedgerId());
        // 校验钱包名称唯一（同账本内）
        validateNameUnique(walletBO.getLedgerId(), walletBO.getName(), null);
        // 插入
        Wallet wallet = BeanUtil.toBean(walletBO, Wallet.class);
        // 按 type 推导并覆盖分组（不信任前端传值）
        Integer groupType = WalletTypeEnum.getGroupByCode(wallet.getType());
        if (groupType == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_TYPE_INVALID);
        }
        wallet.setGroupType(groupType);
        walletMapper.insert(wallet);
        return wallet.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateWallet(WalletBO walletBO) {
        // 校验存在并取出数据库旧钱包
        Wallet oldWallet = validateWalletExists(walletBO.getId());
        // 按数据库旧 wallet.ledgerId 校验归属，禁止通过请求把钱包迁移到他人账本上下文
        validateLedgerExists(oldWallet.getLedgerId());
        // 请求中的 ledgerId 只能等于旧钱包所属账本，防止篡改归属
        if (walletBO.getLedgerId() != null && !Objects.equals(walletBO.getLedgerId(), oldWallet.getLedgerId())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_LEDGER_MISMATCH);
        }
        // 校验钱包名称唯一（同账本内，以旧钱包所属账本为上下文）
        validateNameUnique(oldWallet.getLedgerId(), walletBO.getName(), walletBO.getId());
        // 更新（保留旧钱包所属账本）
        Wallet update = BeanUtil.toBean(walletBO, Wallet.class);
        update.setLedgerId(oldWallet.getLedgerId());
        // 按 type 推导并覆盖分组（不信任前端传值）
        Integer groupType = WalletTypeEnum.getGroupByCode(update.getType());
        if (groupType == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_TYPE_INVALID);
        }
        update.setGroupType(groupType);
        walletMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteWallet(Long id) {
        // 校验存在并校验账本归属（锁定钱包归属的账本）
        Wallet wallet = validateWalletExists(id);
        validateLedgerExists(wallet.getLedgerId());
        // 校验该钱包下无关联账单（防止产生"未分类"脏数据）；
        // 同时覆盖 bill.wallet_id 与 bill.from_wallet_id（转账/借出/借入/还款的关联钱包也不能删除）
        Long billCount = billMapper.selectCount(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getWalletId, id));
        if (billCount != null && billCount > 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_HAS_BILLS);
        }
        Long fromCount = billMapper.selectCount(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getFromWalletId, id));
        if (fromCount != null && fromCount > 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_HAS_BILLS);
        }
        // 删除
        walletMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Wallet getWallet(Long id) {
        Wallet wallet = validateWalletExists(id);
        validateLedgerExists(wallet.getLedgerId());
        return wallet;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PageResult<Wallet> getWalletPage(WalletPageBO pageBO) {
        // 分页必须带账本维度：先校验账本归属，再按当前用户拥有的账本过滤
        if (pageBO.getLedgerId() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_LEDGER_NOT_MATCH);
        }
        validateLedgerExists(pageBO.getLedgerId());
        LambdaQueryWrapperX<Wallet> wrapper = new LambdaQueryWrapperX<>();
        wrapper.eq(Wallet::getLedgerId, pageBO.getLedgerId());
        wrapper.likeIfPresent(Wallet::getName, pageBO.getName());
        wrapper.eqIfPresent(Wallet::getStatus, pageBO.getStatus());
        wrapper.orderByDesc(Wallet::getId);
        return walletMapper.selectPage(pageBO, wrapper);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Wallet> getWalletList(Long ledgerId) {
        // 校验账本归属
        validateLedgerExists(ledgerId);
        return walletMapper.selectList(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, ledgerId)
                .orderByDesc(Wallet::getId));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public WalletAssetSummaryVO getAssetSummary(Long ledgerId) {
        // 校验账本归属
        validateLedgerExists(ledgerId);
        List<Wallet> wallets = walletMapper.selectList(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, ledgerId)
                .orderByAsc(Wallet::getGroupType));
        // 按分组聚合钱包
        Map<Integer, List<Wallet>> groupMap = new LinkedHashMap<>();
        for (Wallet wallet : wallets) {
            Integer g = wallet.getGroupType() == null ? WalletTypeEnum.getGroupByCode(wallet.getType()) : wallet.getGroupType();
            groupMap.computeIfAbsent(g, k -> new ArrayList<>()).add(wallet);
        }
        // 汇总
        BigDecimal totalAsset = BigDecimal.ZERO;
        BigDecimal totalDebt = BigDecimal.ZERO;
        List<WalletAssetSummaryVO.GroupItem> groups = new ArrayList<>();
        for (Map.Entry<Integer, List<Wallet>> entry : groupMap.entrySet()) {
            Integer g = entry.getKey();
            List<Wallet> list = entry.getValue();
            WalletAssetSummaryVO.GroupItem item = new WalletAssetSummaryVO.GroupItem();
            item.setGroup(g);
            item.setGroupName(groupName(g));
            BigDecimal subtotal = BigDecimal.ZERO;
            List<WalletAssetSummaryVO.WalletItem> walletItems = new ArrayList<>();
            for (Wallet w : list) {
                WalletAssetSummaryVO.WalletItem wi = new WalletAssetSummaryVO.WalletItem();
                wi.setId(w.getId());
                wi.setName(w.getName());
                wi.setType(w.getType());
                WalletTypeEnum we = WalletTypeEnum.getByCode(w.getType());
                wi.setTypeName(we != null ? we.getName() : "");
                wi.setIcon(w.getIcon());
                wi.setBalance(w.getBalance());
                BigDecimal bal = w.getBalance() == null ? BigDecimal.ZERO : w.getBalance();
                subtotal = subtotal.add(bal);
                // 分类计入总资产/总负债
                if (isAssetGroup(w, g)) {
                    totalAsset = totalAsset.add(bal);
                } else {
                    totalDebt = totalDebt.add(bal);
                }
                walletItems.add(wi);
            }
            item.setSubtotal(subtotal);
            item.setWallets(walletItems);
            groups.add(item);
        }
        groups.sort(Comparator.comparing(WalletAssetSummaryVO.GroupItem::getGroup));
        WalletAssetSummaryVO result = new WalletAssetSummaryVO();
        result.setTotalAsset(totalAsset);
        result.setTotalDebt(totalDebt);
        result.setNetAsset(totalAsset.subtract(totalDebt));
        result.setGroups(groups);
        return result;
    }

    /**
     * 判断该钱包的余额计入资产（true）还是负债（false）侧
     */
    private boolean isAssetGroup(Wallet wallet, Integer g) {
        // 信贷（2）为负债
        if (g == 2) {
            return false;
        }
        // 债务（6）：应付款（61）为负债，应收款（62）/报销账户（63）为资产
        if (g == 6) {
            return wallet.getType() == null || wallet.getType() != 61;
        }
        // 资金（1）、充值（3）、理财（4）、二手货物（5）均为资产
        return true;
    }

    /**
     * 按分组取分组名称
     */
    private String groupName(Integer g) {
        if (g == null) {
            return "";
        }
        switch (g) {
            case 1:
                return "资金";
            case 2:
                return "信贷";
            case 3:
                return "充值";
            case 4:
                return "理财";
            case 5:
                return "二手货物";
            case 6:
                return "债务";
            default:
                return "";
        }
    }

    private Wallet validateWalletExists(Long id) {
        // 钱包不存在时抛出异常，终止后续操作
        Wallet wallet = walletMapper.selectById(id);
        if (wallet == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_NOT_EXISTS);
        }
        return wallet;
    }

    private void validateLedgerExists(Long ledgerId) {
        // 账本编号为空或账本不存在/不属于当前用户时抛出异常
        if (ledgerId == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_LEDGER_NOT_MATCH);
        }
        ledgerService.validateLedgerOwner(ledgerId);
    }

    private void validateNameUnique(Long ledgerId, String name, Long excludeId) {
        // 名称为空时无需校验
        if (StrUtil.isBlank(name)) {
            return;
        }
        // 同账本内名称不可重复；excludeId 用于修改时排除自身
        Wallet wallet = walletMapper.selectOne(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, ledgerId)
                .eq(Wallet::getName, name)
                .ne(excludeId != null, Wallet::getId, excludeId));
        if (wallet != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_NAME_EXISTS);
        }
    }

}