package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.pojo.bo.WalletScopeBO;
import com.bitledger.pojo.enums.WalletTypeEnum;
import com.bitledger.pojo.vo.WalletAssetScopeVO;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.WalletService;
import com.bitledger.service.WechatWalletMergeMapping;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 钱包 Service 实现
 */
@Service
public class WalletServiceImpl implements WalletService {

    private static final String HISTORICAL_PLACEHOLDER_LABEL = "（历史待核，不计入资产）";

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
        // 已归档旧微信钱包的别名不得重新创建绕路；迁移前旧钱包仍启用时保持原基线
        validateSourceAliasNotRecreated(walletBO.getLedgerId(), walletBO.getName());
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
        // 本方案已归档旧微信钱包禁止改名/状态/余额/类型变动；只读与其它钱包更新保持原基线
        validateNotArchivedWallet(oldWallet);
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
        // 本方案已归档旧微信钱包禁止删除；其它钱包保持原基线
        validateNotArchivedWallet(wallet);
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
        // 复用同一套纯分组/资产负债分类计算，保持旧单账本响应形状不变
        AssetComputation computation = computeAsset(wallets);
        WalletAssetSummaryVO result = new WalletAssetSummaryVO();
        result.setTotalAsset(computation.totalAsset);
        result.setTotalDebt(computation.totalDebt);
        result.setNetAsset(computation.totalAsset.subtract(computation.totalDebt));
        List<WalletAssetSummaryVO.GroupItem> groups = new ArrayList<>();
        for (AssetGroup group : computation.groups) {
            WalletAssetSummaryVO.GroupItem item = new WalletAssetSummaryVO.GroupItem();
            item.setGroup(group.group);
            item.setGroupName(group.groupName);
            item.setSubtotal(group.subtotal);
            List<WalletAssetSummaryVO.WalletItem> walletItems = new ArrayList<>();
            for (Wallet w : group.wallets) {
                if (isArchivedZeroBalanceSource(w)) {
                    continue;
                }
                walletItems.add(toLegacyWalletItem(w));
            }
            item.setWallets(walletItems);
            groups.add(item);
        }
        result.setGroups(groups);
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public WalletAssetScopeVO getAssetScope(WalletScopeBO scopeBO) {
        // 统一从可信登录身份解析实际账本集合；ALL 动态、SELECTED 整组校验
        List<Ledger> ledgers = ledgerService.resolveReadableLedgerScope(scopeBO.getScope(), scopeBO.getLedgerIds());
        WalletAssetScopeVO result = new WalletAssetScopeVO();
        result.setScope(scopeBO.getScope());
        result.setSnapshot(true);
        List<String> ledgerIds = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ledgerIds.add(String.valueOf(ledger.getId()));
        }
        result.setLedgerIds(ledgerIds);
        List<WalletAssetScopeVO.LedgerItem> ledgerItems = new ArrayList<>();
        result.setLedgers(ledgerItems);
        if (ledgers.isEmpty()) {
            // 零账本真空态：空 ledgers、无跨账本总计、不 fallback
            return result;
        }
        Long userId = LoginUserContext.getUserId();
        List<Long> ids = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ids.add(ledger.getId());
        }
        // 一次有界读取范围内全部钱包；SQL 带 owner + 已校验 ledgerIds 双重守卫
        List<Wallet> wallets = walletMapper.selectListByLedgerIdsAndOwner(userId, ids);
        Map<Long, List<Wallet>> walletsByLedger = new LinkedHashMap<>();
        for (Ledger ledger : ledgers) {
            walletsByLedger.put(ledger.getId(), new ArrayList<>());
        }
        if (wallets != null) {
            for (Wallet wallet : wallets) {
                List<Wallet> list = walletsByLedger.get(wallet.getLedgerId());
                if (list != null) {
                    list.add(wallet);
                }
            }
        }
        for (Ledger ledger : ledgers) {
            ledgerItems.add(buildLedgerAssetSnapshot(ledger,
                    walletsByLedger.getOrDefault(ledger.getId(), Collections.emptyList())));
        }
        return result;
    }

    /**
     * 按账本构建资产快照；单账本内币种一致且可确认时才给出合计/小计。
     */
    private WalletAssetScopeVO.LedgerItem buildLedgerAssetSnapshot(Ledger ledger, List<Wallet> wallets) {
        WalletAssetScopeVO.LedgerItem item = new WalletAssetScopeVO.LedgerItem();
        item.setLedgerId(String.valueOf(ledger.getId()));
        item.setLedgerName(ledger.getName());
        // 币种确认：任一 null/空即不可确认；多个不同币种即不一致；均不可相加
        Set<String> currencies = new TreeSet<>();
        boolean unknownCurrency = false;
        for (Wallet wallet : wallets) {
            if (isHistoricalPlaceholder(wallet)) {
                continue;
            }
            String currency = wallet.getCurrency();
            if (currency == null || currency.isBlank()) {
                unknownCurrency = true;
            } else {
                currencies.add(currency);
            }
        }
        boolean amountsAvailable = !unknownCurrency && currencies.size() <= 1;
        item.setAmountsAvailable(amountsAvailable);
        item.setCurrency(amountsAvailable && currencies.size() == 1 ? currencies.iterator().next() : null);
        item.setCurrencies(new ArrayList<>(currencies));
        // 复用现有资产分组/资产-负债分类计算；不可用时合计/小计置 null，但明细与币种保留
        AssetComputation computation = computeAsset(wallets);
        List<WalletAssetScopeVO.GroupItem> groups = new ArrayList<>();
        for (AssetGroup group : computation.groups) {
            WalletAssetScopeVO.GroupItem groupItem = new WalletAssetScopeVO.GroupItem();
            groupItem.setGroup(group.group);
            groupItem.setGroupName(group.groupName);
            groupItem.setSubtotal(amountsAvailable ? group.subtotal : null);
            List<WalletAssetScopeVO.WalletItem> walletItems = new ArrayList<>();
            for (Wallet wallet : group.wallets) {
                if (isArchivedZeroBalanceSource(wallet)) {
                    continue;
                }
                WalletAssetScopeVO.WalletItem wi = new WalletAssetScopeVO.WalletItem();
                wi.setId(String.valueOf(wallet.getId()));
                wi.setName(assetDisplayName(wallet));
                wi.setType(wallet.getType());
                WalletTypeEnum typeEnum = WalletTypeEnum.getByCode(wallet.getType());
                wi.setTypeName(typeEnum != null ? typeEnum.getName() : "");
                wi.setIcon(wallet.getIcon());
                wi.setBalance(wallet.getBalance());
                wi.setCurrency(wallet.getCurrency());
                walletItems.add(wi);
            }
            groupItem.setWallets(walletItems);
            groups.add(groupItem);
        }
        item.setGroups(groups);
        if (amountsAvailable) {
            item.setTotalAsset(computation.totalAsset);
            item.setTotalDebt(computation.totalDebt);
            item.setNetAsset(computation.totalAsset.subtract(computation.totalDebt));
        }
        return item;
    }

    private boolean isArchivedZeroBalanceSource(Wallet wallet) {
        return WechatWalletMergeMapping.isArchivedSource(wallet.getLedgerId(), wallet.getId(), wallet.getStatus())
                && wallet.getBalance() != null && wallet.getBalance().signum() == 0;
    }

    /**
     * 旧单账本资产汇总的钱包项映射（保持原字段与类型）。
     */
    private WalletAssetSummaryVO.WalletItem toLegacyWalletItem(Wallet wallet) {
        WalletAssetSummaryVO.WalletItem wi = new WalletAssetSummaryVO.WalletItem();
        wi.setId(wallet.getId());
        wi.setName(assetDisplayName(wallet));
        wi.setType(wallet.getType());
        WalletTypeEnum typeEnum = WalletTypeEnum.getByCode(wallet.getType());
        wi.setTypeName(typeEnum != null ? typeEnum.getName() : "");
        wi.setIcon(wallet.getIcon());
        wi.setBalance(wallet.getBalance());
        return wi;
    }

    /**
     * 现有资产算法：按分组聚合钱包，并按同一规则计入资产/负债。
     */
    private AssetComputation computeAsset(List<Wallet> wallets) {
        Map<Integer, List<Wallet>> groupMap = new LinkedHashMap<>();
        for (Wallet wallet : wallets) {
            Integer g = wallet.getGroupType() == null
                    ? WalletTypeEnum.getGroupByCode(wallet.getType()) : wallet.getGroupType();
            groupMap.computeIfAbsent(g, k -> new ArrayList<>()).add(wallet);
        }
        BigDecimal totalAsset = BigDecimal.ZERO;
        BigDecimal totalDebt = BigDecimal.ZERO;
        List<AssetGroup> groups = new ArrayList<>();
        for (Map.Entry<Integer, List<Wallet>> entry : groupMap.entrySet()) {
            Integer g = entry.getKey();
            List<Wallet> list = entry.getValue();
            BigDecimal subtotal = BigDecimal.ZERO;
            for (Wallet w : list) {
                if (isHistoricalPlaceholder(w)) {
                    continue;
                }
                BigDecimal bal = w.getBalance() == null ? BigDecimal.ZERO : w.getBalance();
                subtotal = subtotal.add(bal);
                // 信贷余额为负数代表欠款；正数代表溢缴款/资产。逐钱包分类，不能跨账户抵销。
                if (g != null && g == 2) {
                    if (bal.signum() < 0) {
                        totalDebt = totalDebt.add(bal.abs());
                    } else {
                        totalAsset = totalAsset.add(bal);
                    }
                } else if (isAssetGroup(w, g)) {
                    totalAsset = totalAsset.add(bal);
                } else {
                    totalDebt = totalDebt.add(bal);
                }
            }
            groups.add(new AssetGroup(g, groupName(g), subtotal, list));
        }
        groups.sort(Comparator.comparing((AssetGroup assetGroup) -> assetGroup.group));
        AssetComputation computation = new AssetComputation();
        computation.totalAsset = totalAsset;
        computation.totalDebt = totalDebt;
        computation.groups = groups;
        return computation;
    }

    private boolean isHistoricalPlaceholder(Wallet wallet) {
        Long ledgerId = wallet.getLedgerId();
        Long walletId = wallet.getId();
        return Objects.equals(wallet.getType(), 19)
                && (Objects.equals(ledgerId, 2092527586858618882L)
                && Objects.equals(walletId, 2092527587194163246L)
                || Objects.equals(ledgerId, 2092527586858618885L)
                && Objects.equals(walletId, 2092527587194163228L));
    }

    private String assetDisplayName(Wallet wallet) {
        return isHistoricalPlaceholder(wallet)
                ? wallet.getName() + HISTORICAL_PLACEHOLDER_LABEL
                : wallet.getName();
    }

    /**
     * 资产计算中间结果（复用旧单账本与新多账本分组）。
     */
    private static class AssetComputation {
        private BigDecimal totalAsset;
        private BigDecimal totalDebt;
        private List<AssetGroup> groups;
    }

    /**
     * 单个钱包分组（含分组小计与钱包明细，供旧/新 VO 映射）。
     */
    private static class AssetGroup {
        private final Integer group;
        private final String groupName;
        private final BigDecimal subtotal;
        private final List<Wallet> wallets;

        private AssetGroup(Integer group, String groupName, BigDecimal subtotal, List<Wallet> wallets) {
            this.group = group;
            this.groupName = groupName;
            this.subtotal = subtotal;
            this.wallets = wallets;
        }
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

    /**
     * 本方案已归档旧微信钱包不得再改名、改状态、改余额或删除；只读与其它钱包保持原基线。
     */
    private void validateNotArchivedWallet(Wallet wallet) {
        if (WechatWalletMergeMapping.isArchivedSource(wallet.getLedgerId(), wallet.getId(), wallet.getStatus())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_ARCHIVED);
        }
    }

    /**
     * 已归档旧微信钱包的别名（微信）不得在同账本重新创建；迁移前旧钱包仍启用时保持原基线。
     */
    private void validateSourceAliasNotRecreated(Long ledgerId, String name) {
        if (!WechatWalletMergeMapping.isSourceAlias(ledgerId, name)) {
            return;
        }
        Long sourceId = WechatWalletMergeMapping.sourceIdForLedger(ledgerId);
        if (sourceId == null) {
            return;
        }
        Wallet source = walletMapper.selectById(sourceId);
        if (source != null
                && WechatWalletMergeMapping.isArchivedSource(ledgerId, source.getId(), source.getStatus())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_ARCHIVED);
        }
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
