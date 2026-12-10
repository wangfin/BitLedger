package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.pojo.bo.WalletScopeBO;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.pojo.vo.WalletAssetScopeVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.WechatWalletMergeMapping;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 钱包 Service 安全语义回归测试（第 1/2 批收尾）
 */
class WalletServiceImplTest {

    private WalletServiceImpl walletService;
    private WalletMapper walletMapper;
    private BillMapper billMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        walletService = new WalletServiceImpl();
        walletMapper = Mockito.mock(WalletMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(walletService, "walletMapper", walletMapper);
        inject(walletService, "billMapper", billMapper);
        inject(walletService, "ledgerService", ledgerService);
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Wallet wallet(long id, long ledgerId) {
        Wallet w = new Wallet();
        w.setId(id);
        w.setLedgerId(ledgerId);
        w.setName("现金");
        w.setType(11);
        return w;
    }

    @Test
    void updateWallet_checksOwnershipOnOldWalletLedger() {
        // IDOR 防越权：updateWallet 必须先按数据库旧 wallet.ledgerId 校验归属
        Wallet old = wallet(1L, 10L);
        when(walletMapper.selectById(1L)).thenReturn(old);
        when(ledgerService.validateLedgerOwner(10L)).thenThrow(
                ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS));

        WalletBO bo = new WalletBO();
        bo.setId(1L);
        bo.setLedgerId(99L); // 恶意请求指向他人账本
        bo.setName("现金");
        bo.setBalance(BigDecimal.ZERO);
        bo.setType(11);
        ServiceException e = assertThrows(ServiceException.class, () -> walletService.updateWallet(bo));
        assertEquals(ErrorCodeConstants.LEDGER_NOT_EXISTS.getCode(), e.getCode());
        verify(walletMapper, never()).updateById(Mockito.<Wallet>any());
    }

    @Test
    void updateWallet_ledgerIdInRequestMustEqualOldWalletLedger() {
        // 请求 ledgerId 与旧钱包不一致时拒绝，防止把钱包迁移到他人上下文
        Wallet old = wallet(1L, 10L);
        when(walletMapper.selectById(1L)).thenReturn(old);
        WalletBO bo = new WalletBO();
        bo.setId(1L);
        bo.setLedgerId(99L);
        bo.setName("现金");
        bo.setBalance(BigDecimal.ZERO);
        bo.setType(11);
        ServiceException e = assertThrows(ServiceException.class, () -> walletService.updateWallet(bo));
        assertEquals(ErrorCodeConstants.WALLET_LEDGER_MISMATCH.getCode(), e.getCode());
    }

    @Test
    void getWalletPage_requiresLedgerAndOwnershipCheck() {
        // getWalletPage 必须按当前用户拥有的账本过滤；无 ledgerId 拒绝
        WalletPageBO pageBO = new WalletPageBO();
        pageBO.setPageNo(1);
        pageBO.setPageSize(10);
        ServiceException e = assertThrows(ServiceException.class, () -> walletService.getWalletPage(pageBO));
        assertEquals(ErrorCodeConstants.WALLET_LEDGER_NOT_MATCH.getCode(), e.getCode());

        // 带 ledgerId 时校验归属
        pageBO.setLedgerId(10L);
        when(ledgerService.validateLedgerOwner(10L)).thenThrow(
                ServiceExceptionUtil.exception(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN));
        ServiceException e2 = assertThrows(ServiceException.class, () -> walletService.getWalletPage(pageBO));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN.getCode(), e2.getCode());
    }

    @Test
    void getWalletPage_filtersByOwnedLedger() {
        WalletPageBO pageBO = new WalletPageBO();
        pageBO.setPageNo(1);
        pageBO.setPageSize(10);
        pageBO.setLedgerId(10L);
        when(ledgerService.validateLedgerOwner(10L)).thenReturn(null);
        when(walletMapper.selectPage(any(com.bitledger.utils.PageParam.class), any(Wrapper.class))).thenReturn(
                new PageResult<>(Collections.singletonList(wallet(1L, 10L)), 1L));
        PageResult<Wallet> result = walletService.getWalletPage(pageBO);
        assertNotNull(result);
        assertEquals(1, result.getTotal());
    }

    @Test
    void deleteWallet_checksBothWalletIdAndFromWalletId() {
        // 钱包被引用为关联钱包（bill.from_wallet_id，转账/借出/借入/还款）时同样禁止删除
        // 场景 A：wallet_id 命中 → 拒绝
        when(walletMapper.selectById(1L)).thenReturn(wallet(1L, 10L));
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class, () -> walletService.deleteWallet(1L));
        assertEquals(ErrorCodeConstants.WALLET_HAS_BILLS.getCode(), e.getCode());

        // 场景 B：wallet_id 未命中，但 from_wallet_id 命中 → 同样拒绝（第二次调用 selectCount 返回 0）
        Mockito.reset(walletMapper, billMapper);
        when(walletMapper.selectById(1L)).thenReturn(wallet(1L, 10L));
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L, 1L);
        ServiceException e2 = assertThrows(ServiceException.class, () -> walletService.deleteWallet(1L));
        assertEquals(ErrorCodeConstants.WALLET_HAS_BILLS.getCode(), e2.getCode());
        // 校验失败后不得删除钱包
        verify(walletMapper, never()).deleteById(1L);
    }

    @Test
    void getAssetSummary_classifiesCreditBalancesPerWalletWithoutChangingSubtotal() {
        Wallet debt = wallet(1L, 10L);
        debt.setType(21);
        debt.setGroupType(2);
        debt.setBalance(new BigDecimal("-20"));
        Wallet overpayment = wallet(2L, 10L);
        overpayment.setType(21);
        overpayment.setGroupType(2);
        overpayment.setBalance(new BigDecimal("10"));
        when(ledgerService.validateLedgerOwner(10L)).thenReturn(null);
        when(walletMapper.selectList(any(Wrapper.class))).thenReturn(
                List.of(debt), List.of(overpayment), List.of(debt, overpayment));

        WalletAssetSummaryVO debtSummary = walletService.getAssetSummary(10L);
        WalletAssetSummaryVO overpaymentSummary = walletService.getAssetSummary(10L);
        WalletAssetSummaryVO summary = walletService.getAssetSummary(10L);

        assertEquals(BigDecimal.ZERO, debtSummary.getTotalAsset());
        assertEquals(new BigDecimal("20"), debtSummary.getTotalDebt());
        assertEquals(new BigDecimal("10"), overpaymentSummary.getTotalAsset());
        assertEquals(BigDecimal.ZERO, overpaymentSummary.getTotalDebt());
        assertEquals(new BigDecimal("10"), summary.getTotalAsset());
        assertEquals(new BigDecimal("20"), summary.getTotalDebt());
        assertEquals(new BigDecimal("-10"), summary.getNetAsset());
        assertEquals(new BigDecimal("-10"), summary.getGroups().get(0).getSubtotal());
    }

    @Test
    void getAssetSummary_hidesOnlyArchivedZeroBalanceSourceFromDetails() {
        Wallet archived = wallet(WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID,
                WechatWalletMergeMapping.DAILY_LEDGER_ID);
        archived.setStatus(1);
        archived.setBalance(BigDecimal.ZERO);
        Wallet ordinaryDisabled = wallet(3L, WechatWalletMergeMapping.DAILY_LEDGER_ID);
        ordinaryDisabled.setStatus(1);
        ordinaryDisabled.setBalance(new BigDecimal("5"));
        Wallet target = wallet(WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID,
                WechatWalletMergeMapping.DAILY_LEDGER_ID);
        target.setBalance(new BigDecimal("20"));
        when(ledgerService.validateLedgerOwner(WechatWalletMergeMapping.DAILY_LEDGER_ID)).thenReturn(null);
        when(walletMapper.selectList(any(Wrapper.class))).thenReturn(List.of(archived, ordinaryDisabled, target));

        WalletAssetSummaryVO result = walletService.getAssetSummary(WechatWalletMergeMapping.DAILY_LEDGER_ID);

        assertEquals(new BigDecimal("25"), result.getTotalAsset());
        assertEquals(new BigDecimal("25"), result.getGroups().get(0).getSubtotal());
        assertEquals(List.of(3L, WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID),
                result.getGroups().get(0).getWallets().stream().map(WalletAssetSummaryVO.WalletItem::getId).toList());
    }

    @Test
    void getAssetScope_hidesArchivedZeroSourceButPreservesOtherWalletsAndTotals() {
        long userId = 940_001L;
        long otherLedgerId = 940_011L;
        Ledger dailyLedger = new Ledger();
        dailyLedger.setId(WechatWalletMergeMapping.DAILY_LEDGER_ID);
        dailyLedger.setName("日常");
        Ledger otherLedger = new Ledger();
        otherLedger.setId(otherLedgerId);
        otherLedger.setName("其他");
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), any()))
                .thenReturn(List.of(dailyLedger, otherLedger));

        Wallet archivedZero = wallet(WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID,
                WechatWalletMergeMapping.DAILY_LEDGER_ID);
        archivedZero.setCurrency("CNY");
        archivedZero.setStatus(1);
        archivedZero.setBalance(BigDecimal.ZERO);
        Wallet archivedNonzero = wallet(WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID,
                WechatWalletMergeMapping.DAILY_LEDGER_ID);
        archivedNonzero.setCurrency("CNY");
        archivedNonzero.setStatus(1);
        archivedNonzero.setBalance(new BigDecimal("4"));
        Wallet unarchivedSource = wallet(WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID,
                WechatWalletMergeMapping.DAILY_LEDGER_ID);
        unarchivedSource.setCurrency("CNY");
        unarchivedSource.setStatus(0);
        unarchivedSource.setBalance(new BigDecimal("2"));
        Wallet ordinaryDisabled = wallet(3L, WechatWalletMergeMapping.DAILY_LEDGER_ID);
        ordinaryDisabled.setCurrency("CNY");
        ordinaryDisabled.setStatus(1);
        ordinaryDisabled.setBalance(new BigDecimal("5"));
        Wallet target = wallet(WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID,
                WechatWalletMergeMapping.DAILY_LEDGER_ID);
        target.setCurrency("CNY");
        target.setBalance(new BigDecimal("20"));
        List<Wallet> wallets = List.of(archivedZero, archivedNonzero, unarchivedSource, ordinaryDisabled, target);
        when(walletMapper.selectListByLedgerIdsAndOwner(anyLong(), anyList())).thenReturn(wallets);

        WalletScopeBO scope = new WalletScopeBO();
        scope.setScope("SELECTED");
        scope.setLedgerIds(List.of(String.valueOf(WechatWalletMergeMapping.DAILY_LEDGER_ID),
                String.valueOf(otherLedgerId)));
        LoginUserContext.set(new LoginUserContext.LoginUser(userId, "asset_test"));
        try {
            WalletAssetScopeVO result = walletService.getAssetScope(scope);
            WalletAssetScopeVO.LedgerItem daily = result.getLedgers().get(0);
            assertEquals(new BigDecimal("31"), daily.getTotalAsset());
            assertEquals(new BigDecimal("31"), daily.getGroups().get(0).getSubtotal());
            assertEquals(List.of(
                    String.valueOf(WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID),
                    String.valueOf(WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID),
                    "3",
                    String.valueOf(WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID)),
                    daily.getGroups().get(0).getWallets().stream()
                            .map(WalletAssetScopeVO.WalletItem::getId).toList());
            assertEquals(new BigDecimal("31"), daily.getNetAsset());
            assertEquals(List.of(), result.getLedgers().get(1).getGroups());
        } finally {
            LoginUserContext.clear();
        }
    }

    @Test
    void getAssetSummary_excludesOnlyExactHistoricalPlaceholderFromAssets() {
        long ledgerId = 2092527586858618882L;
        Wallet placeholder = wallet(2092527587194163246L, ledgerId);
        placeholder.setName("未指定账户");
        placeholder.setType(19);
        placeholder.setGroupType(1);
        placeholder.setCurrency("CNY");
        placeholder.setBalance(new BigDecimal("-1142.40"));
        Wallet sameNameDifferentId = wallet(2092527587194163247L, ledgerId);
        sameNameDifferentId.setName("未指定账户");
        sameNameDifferentId.setType(19);
        sameNameDifferentId.setGroupType(1);
        sameNameDifferentId.setCurrency("CNY");
        sameNameDifferentId.setBalance(new BigDecimal("1721044.91"));
        when(ledgerService.validateLedgerOwner(ledgerId)).thenReturn(null);
        when(walletMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(placeholder, sameNameDifferentId));

        WalletAssetSummaryVO result = walletService.getAssetSummary(ledgerId);

        assertEquals(new BigDecimal("1721044.91"), result.getTotalAsset());
        assertEquals(BigDecimal.ZERO, result.getTotalDebt());
        assertEquals(new BigDecimal("1721044.91"), result.getNetAsset());
        assertEquals(new BigDecimal("1721044.91"), result.getGroups().get(0).getSubtotal());
        assertEquals(2, result.getGroups().get(0).getWallets().size());
        assertEquals("未指定账户（历史待核，不计入资产）",
                result.getGroups().get(0).getWallets().get(0).getName());
        assertEquals("未指定账户", result.getGroups().get(0).getWallets().get(1).getName());
        assertEquals(new BigDecimal("-1142.40"),
                result.getGroups().get(0).getWallets().get(0).getBalance());
    }

    @Test
    void getAssetScope_excludesPlaceholderFromTotalsAndCurrencyButKeepsItsDetails() {
        long dailyLedgerId = 2092527586858618882L;
        long travelLedgerId = 2092527586858618885L;
        Ledger dailyLedger = new Ledger();
        dailyLedger.setId(dailyLedgerId);
        dailyLedger.setName("日常");
        Ledger travelLedger = new Ledger();
        travelLedger.setId(travelLedgerId);
        travelLedger.setName("旅行");
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), any()))
                .thenReturn(List.of(dailyLedger, travelLedger));

        Wallet dailyPlaceholder = wallet(2092527587194163246L, dailyLedgerId);
        dailyPlaceholder.setName("未指定账户");
        dailyPlaceholder.setType(19);
        dailyPlaceholder.setGroupType(1);
        dailyPlaceholder.setCurrency("EUR");
        dailyPlaceholder.setBalance(new BigDecimal("-1142.40"));
        Wallet dailyRealSameName = wallet(2092527587194163247L, dailyLedgerId);
        dailyRealSameName.setName("未指定账户");
        dailyRealSameName.setType(19);
        dailyRealSameName.setGroupType(1);
        dailyRealSameName.setCurrency("CNY");
        dailyRealSameName.setBalance(new BigDecimal("2.00"));
        Wallet dailyCash = wallet(1L, dailyLedgerId);
        dailyCash.setGroupType(1);
        dailyCash.setCurrency("CNY");
        dailyCash.setBalance(new BigDecimal("1721044.91"));

        Wallet travelPlaceholder = wallet(2092527587194163228L, travelLedgerId);
        travelPlaceholder.setName("未指定账户");
        travelPlaceholder.setType(19);
        travelPlaceholder.setGroupType(1);
        travelPlaceholder.setCurrency("EUR");
        travelPlaceholder.setBalance(BigDecimal.ZERO);
        Wallet travelCash = wallet(2L, travelLedgerId);
        travelCash.setGroupType(1);
        travelCash.setCurrency("USD");
        travelCash.setBalance(new BigDecimal("100.00"));
        when(walletMapper.selectListByLedgerIdsAndOwner(anyLong(), anyList()))
                .thenReturn(List.of(dailyPlaceholder, dailyRealSameName, dailyCash,
                        travelPlaceholder, travelCash));

        WalletScopeBO scope = new WalletScopeBO();
        scope.setScope("SELECTED");
        scope.setLedgerIds(List.of(String.valueOf(dailyLedgerId), String.valueOf(travelLedgerId)));
        LoginUserContext.set(new LoginUserContext.LoginUser(940_001L, "asset_test"));
        try {
            WalletAssetScopeVO result = walletService.getAssetScope(scope);
            WalletAssetScopeVO.LedgerItem daily = result.getLedgers().get(0);
            assertEquals("CNY", daily.getCurrency());
            assertEquals(List.of("CNY"), daily.getCurrencies());
            assertEquals(new BigDecimal("1721046.91"), daily.getTotalAsset());
            assertEquals(new BigDecimal("1721046.91"), daily.getGroups().get(0).getSubtotal());
            assertEquals(3, daily.getGroups().get(0).getWallets().size());
            assertEquals("未指定账户（历史待核，不计入资产）",
                    daily.getGroups().get(0).getWallets().get(0).getName());
            assertEquals("未指定账户", daily.getGroups().get(0).getWallets().get(1).getName());
            assertEquals(new BigDecimal("-1142.40"),
                    daily.getGroups().get(0).getWallets().get(0).getBalance());

            WalletAssetScopeVO.LedgerItem travel = result.getLedgers().get(1);
            assertEquals("USD", travel.getCurrency());
            assertEquals(List.of("USD"), travel.getCurrencies());
            assertEquals(new BigDecimal("100.00"), travel.getTotalAsset());
            assertEquals(new BigDecimal("100.00"), travel.getGroups().get(0).getSubtotal());
            assertEquals(2, travel.getGroups().get(0).getWallets().size());
            assertEquals("未指定账户（历史待核，不计入资产）",
                    travel.getGroups().get(0).getWallets().get(0).getName());
        } finally {
            LoginUserContext.clear();
        }
    }

    @Test
    void getAssetSummary_classifiesCreditBalancesPerWalletAndPreservesRawValues() {
        Wallet creditDebt = wallet(1L, 10L);
        creditDebt.setType(21);
        creditDebt.setGroupType(2);
        creditDebt.setBalance(new BigDecimal("-20"));
        Wallet creditOverpayment = wallet(2L, 10L);
        creditOverpayment.setType(21);
        creditOverpayment.setGroupType(2);
        creditOverpayment.setBalance(new BigDecimal("10"));
        Wallet cash = wallet(3L, 10L);
        cash.setGroupType(1);
        cash.setBalance(new BigDecimal("-5"));
        Wallet payable = wallet(4L, 10L);
        payable.setType(61);
        payable.setGroupType(6);
        payable.setBalance(new BigDecimal("7"));
        Wallet receivable = wallet(5L, 10L);
        receivable.setType(62);
        receivable.setGroupType(6);
        receivable.setBalance(new BigDecimal("9"));
        Wallet negativePayable = wallet(6L, 10L);
        negativePayable.setType(61);
        negativePayable.setGroupType(6);
        negativePayable.setBalance(new BigDecimal("-3"));
        Wallet negativeReceivable = wallet(7L, 10L);
        negativeReceivable.setType(62);
        negativeReceivable.setGroupType(6);
        negativeReceivable.setBalance(new BigDecimal("-4"));
        when(ledgerService.validateLedgerOwner(10L)).thenReturn(null);
        when(walletMapper.selectList(any(Wrapper.class))).thenReturn(
                List.of(creditDebt, creditOverpayment, cash, payable, receivable, negativePayable, negativeReceivable));

        WalletAssetSummaryVO summary = walletService.getAssetSummary(10L);

        assertEquals(new BigDecimal("10"), summary.getTotalAsset());
        assertEquals(new BigDecimal("24"), summary.getTotalDebt());
        assertEquals(new BigDecimal("-14"), summary.getNetAsset());
        assertEquals(new BigDecimal("-20"), summary.getGroups().get(1).getWallets().get(0).getBalance());
        assertEquals(new BigDecimal("-10"), summary.getGroups().get(1).getSubtotal());
        assertEquals(new BigDecimal("9"), summary.getGroups().get(2).getSubtotal());
    }

    @Test
    void getAssetSummary_refundsAndRepaymentTransfersPreserveNetAsset() {
        Wallet debt = wallet(1L, 10L);
        debt.setType(21);
        debt.setGroupType(2);
        debt.setBalance(new BigDecimal("-100"));
        Wallet cash = wallet(2L, 10L);
        cash.setGroupType(1);
        cash.setBalance(new BigDecimal("-20"));
        Wallet partialRefund = wallet(3L, 10L);
        partialRefund.setType(21);
        partialRefund.setGroupType(2);
        partialRefund.setBalance(new BigDecimal("-70"));
        Wallet afterRepayment = wallet(4L, 10L);
        afterRepayment.setType(21);
        afterRepayment.setGroupType(2);
        afterRepayment.setBalance(new BigDecimal("-70"));
        Wallet cashAfterRepayment = wallet(5L, 10L);
        cashAfterRepayment.setGroupType(1);
        cashAfterRepayment.setBalance(new BigDecimal("-50"));
        Wallet refundBeyondDebt = wallet(6L, 10L);
        refundBeyondDebt.setType(21);
        refundBeyondDebt.setGroupType(2);
        refundBeyondDebt.setBalance(new BigDecimal("20"));
        when(ledgerService.validateLedgerOwner(10L)).thenReturn(null);
        when(walletMapper.selectList(any(Wrapper.class))).thenReturn(
                List.of(debt, cash), List.of(partialRefund, cash),
                List.of(afterRepayment, cashAfterRepayment), List.of(refundBeyondDebt));

        WalletAssetSummaryVO before = walletService.getAssetSummary(10L);
        WalletAssetSummaryVO afterRefund = walletService.getAssetSummary(10L);
        WalletAssetSummaryVO afterRepaymentSummary = walletService.getAssetSummary(10L);
        WalletAssetSummaryVO afterRefundExceedsDebt = walletService.getAssetSummary(10L);

        assertEquals(new BigDecimal("100"), before.getTotalDebt());
        assertEquals(new BigDecimal("70"), afterRefund.getTotalDebt());
        assertEquals(before.getNetAsset(), afterRepaymentSummary.getNetAsset());
        assertEquals(BigDecimal.ZERO, afterRefundExceedsDebt.getTotalDebt());
        assertEquals(new BigDecimal("20"), afterRefundExceedsDebt.getTotalAsset());
    }
}
