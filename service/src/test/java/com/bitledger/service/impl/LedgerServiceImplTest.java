package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.LedgerBO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账本 Service 同名与归属语义回归测试
 * 覆盖：原名更新（排除自身）、同用户重名拒绝、不同用户可同名、update 按数据库旧账本校验归属
 */
class LedgerServiceImplTest {

    private LedgerServiceImpl ledgerService;
    private LedgerMapper ledgerMapper;
    private WalletMapper walletMapper;
    private BillMapper billMapper;

    @BeforeEach
    void setUp() {
        ledgerService = new LedgerServiceImpl();
        ledgerMapper = Mockito.mock(LedgerMapper.class);
        walletMapper = Mockito.mock(WalletMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        inject(ledgerService, "ledgerMapper", ledgerMapper);
        inject(ledgerService, "walletMapper", walletMapper);
        inject(ledgerService, "billMapper", billMapper);
        LoginUserContext.set(new LoginUser(1L, "tester"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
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

    private Ledger ledger(long id, long userId, String name) {
        Ledger l = new Ledger();
        l.setId(id);
        l.setUserId(userId);
        l.setName(name);
        return l;
    }

    private LedgerBO bo(Long id, String name) {
        LedgerBO bo = new LedgerBO();
        bo.setId(id);
        bo.setName(name);
        bo.setStatus(0);
        return bo;
    }

    @Test
    void updateLedger_withSameNameAllowsSelf() {
        // 原名更新（不改名）：唯一性校验必须排除自身，不抛名称重复
        when(ledgerMapper.selectById(1L)).thenReturn(ledger(1L, 1L, "日常"));
        ledgerService.updateLedger(bo(1L, "日常"));
        verify(ledgerMapper).updateById(any(Ledger.class));
    }

    @Test
    void updateLedger_withDuplicateNameRejected() {
        // 同用户重名拒绝：改名为他人已有账本名称时报 LEDGER_NAME_EXISTS
        when(ledgerMapper.selectById(1L)).thenReturn(ledger(1L, 1L, "日常"));
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(ledger(2L, 1L, "旅行"));
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.updateLedger(bo(1L, "旅行")));
        assertEquals(ErrorCodeConstants.LEDGER_NAME_EXISTS.getCode(), e.getCode());
        verify(ledgerMapper, never()).updateById(Mockito.<Ledger>any());
    }

    @Test
    void createLedger_withDuplicateNameRejected() {
        // 同用户新增重名拒绝
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(ledger(2L, 1L, "日常"));
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.createLedger(bo(null, "日常")));
        assertEquals(ErrorCodeConstants.LEDGER_NAME_EXISTS.getCode(), e.getCode());
        verify(ledgerMapper, never()).insert(Mockito.<Ledger>any());
    }

    @Test
    void updateLedger_withDifferentUserSameNameAllowed() {
        // 不同用户可同名：他人账本同名不冲突（selectOne 未命中），且 update 前先按旧账本归属校验通过
        when(ledgerMapper.selectById(1L)).thenReturn(ledger(1L, 1L, "旅行"));
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        ledgerService.updateLedger(bo(1L, "旅行"));
        verify(ledgerMapper).updateById(any(Ledger.class));
    }

    @Test
    void updateLedger_checksOwnershipOnOldRecord() {
        // update 按数据库旧账本校验归属：他人账本不可改（非本人抛 FORBIDDEN）
        when(ledgerMapper.selectById(1L)).thenReturn(ledger(1L, 99L, "他人账本"));
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.updateLedger(bo(1L, "改名")));
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
        verify(ledgerMapper, never()).updateById(Mockito.<Ledger>any());
    }

    @Test
    void updateLedger_notExistsRejected() {
        // 账本不存在抛 LEDGER_NOT_EXISTS
        when(ledgerMapper.selectById(1L)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.updateLedger(bo(1L, "改名")));
        assertEquals(ErrorCodeConstants.LEDGER_NOT_EXISTS.getCode(), e.getCode());
        verify(ledgerMapper, never()).updateById(Mockito.<Ledger>any());
    }

    @Test
    void createLedger_usesExcludeIdNull() {
        // create 传 excludeId=null：不生成 id <> null 恒假条件，insert 成功
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        when(ledgerMapper.insert(any(Ledger.class))).thenAnswer(inv -> {
            Ledger l = inv.getArgument(0);
            l.setId(10L);
            return 1;
        });
        Long id = ledgerService.createLedger(bo(null, "新账本"));
        assertEquals(10L, id);
        verify(ledgerMapper).insert(any(Ledger.class));
    }
}
