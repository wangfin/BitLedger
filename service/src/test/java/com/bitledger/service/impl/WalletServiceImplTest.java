package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletBO;
import com.bitledger.pojo.bo.WalletPageBO;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
}
