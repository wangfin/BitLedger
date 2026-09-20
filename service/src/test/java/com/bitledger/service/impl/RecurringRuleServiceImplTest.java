package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.RecurringRuleMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.RecurringRule;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.service.BillService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 周期记账规则安全语义回归测试（第 1/2 批收尾：HTTP trigger 归属校验 + 登录上下文保存/恢复）
 */
class RecurringRuleServiceImplTest {

    private RecurringRuleServiceImpl recurringRuleService;
    private RecurringRuleMapper recurringRuleMapper;
    private LedgerService ledgerService;
    private LedgerMapper ledgerMapper;
    private BillMapper billMapper;
    private BillService billService;

    @BeforeEach
    void setUp() {
        recurringRuleService = new RecurringRuleServiceImpl();
        recurringRuleMapper = Mockito.mock(RecurringRuleMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        WalletMapper walletMapper = Mockito.mock(WalletMapper.class);
        CategoryMapper categoryMapper = Mockito.mock(CategoryMapper.class);
        ledgerMapper = Mockito.mock(LedgerMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        billService = Mockito.mock(BillService.class);
        inject(recurringRuleService, "recurringRuleMapper", recurringRuleMapper);
        inject(recurringRuleService, "walletMapper", walletMapper);
        inject(recurringRuleService, "categoryMapper", categoryMapper);
        inject(recurringRuleService, "ledgerMapper", ledgerMapper);
        inject(recurringRuleService, "billMapper", billMapper);
        inject(recurringRuleService, "billService", billService);
        inject(recurringRuleService, "ledgerService", ledgerService);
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

    private RecurringRule rule(long id, long ledgerId, long walletId, long categoryId) {
        RecurringRule rule = new RecurringRule();
        rule.setId(id);
        rule.setLedgerId(ledgerId);
        rule.setWalletId(walletId);
        rule.setCategoryId(categoryId);
        rule.setType(1);
        rule.setAmount(new BigDecimal("10.00"));
        rule.setPeriodType(1);
        rule.setDayOfMonth(1);
        return rule;
    }

    @Test
    void validateRuleOwner_ruleNotOwnedByCurrentUser_forbidden() {
        // HTTP trigger 前必须校验当前用户拥有该规则；他人规则抛 403
        RecurringRule rule = new RecurringRule();
        rule.setId(1L);
        rule.setLedgerId(99L);
        when(recurringRuleMapper.selectById(1L)).thenReturn(rule);
        when(ledgerService.validateLedgerOwner(99L)).thenThrow(
                ServiceExceptionUtil.exception(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN));
        ServiceException e = assertThrows(ServiceException.class, () -> recurringRuleService.validateRuleOwner(1L));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
    }

    @Test
    void validateRuleOwner_ruleNotExists_rejected() {
        when(recurringRuleMapper.selectById(1L)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class, () -> recurringRuleService.validateRuleOwner(1L));
        assertEquals(ErrorCodeConstants.RECURRING_RULE_NOT_EXISTS.getCode(), e.getCode());
    }

    @Test
    void generateBill_withPriorContext_restoresItInsteadOfClearing() {
        // 调用前存在登录上下文（如 HTTP 请求）：generateBill 结束后应恢复，而非无条件 clear
        LoginUserContext.set(new LoginUser(5L, "httpUser"));
        RecurringRule rule = rule(1L, 10L, 100L, 1L);
        when(recurringRuleMapper.selectById(1L)).thenReturn(rule);
        when(billMapper.selectCountByRecurring(1L, "2026-09")).thenReturn(0L);
        when(ledgerMapper.selectById(10L)).thenReturn(new Ledger() {{
            setId(10L);
            setUserId(5L);
        }});
        when(billService.createRecurringBill(any(BillBO.class))).thenReturn(200L);

        Long id = recurringRuleService.generateBill(1L, LocalDate.of(2026, 9, 1));
        assertEquals(200L, id.longValue());
        // 调用前上下文被恢复
        assertEquals(5L, LoginUserContext.getUserId(), "generateBill 后应恢复调用前的登录上下文");
        verify(billService).createRecurringBill(any(BillBO.class));
    }

    @Test
    void generateBill_withoutPriorContext_clearsAfter() {
        // 定时任务无登录上下文：generateBill 结束后应 clear（不留残余上下文）
        LoginUserContext.clear();
        RecurringRule rule = rule(1L, 10L, 100L, 1L);
        when(recurringRuleMapper.selectById(1L)).thenReturn(rule);
        when(billMapper.selectCountByRecurring(1L, "2026-09")).thenReturn(0L);
        when(ledgerMapper.selectById(10L)).thenReturn(new Ledger() {{
            setId(10L);
            setUserId(5L);
        }});
        when(billService.createRecurringBill(any(BillBO.class))).thenReturn(200L);

        Long id = recurringRuleService.generateBill(1L, LocalDate.of(2026, 9, 1));
        assertEquals(200L, id.longValue());
        assertNull(LoginUserContext.get(), "无调用前上下文时应清空");
    }
}
