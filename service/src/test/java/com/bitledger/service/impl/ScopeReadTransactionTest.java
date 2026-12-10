package com.bitledger.service.impl;

import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.bo.StatsScopeBO;
import com.bitledger.pojo.bo.WalletScopeBO;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 新范围读端点的最小一致读事务配置锁定：
 * 同一响应内的币种门/汇总/趋势/明细必须处于同一只读快照事务，不能沿用跨连接的 SUPPORTS。
 */
class ScopeReadTransactionTest {

    @Test
    void calendarMonthScopeUsesReadOnlyRequiredTransaction() throws Exception {
        assertReadOnlyRequired(StatsServiceImpl.class.getMethod(
                "getCalendarMonthScope", StatsCalendarScopeBO.class));
    }

    @Test
    void calendarDayScopeUsesReadOnlyRequiredTransaction() throws Exception {
        assertReadOnlyRequired(BillServiceImpl.class.getMethod(
                "getCalendarDayScope", BillCalendarDayScopeBO.class));
    }

    @Test
    void statsScopeUsesReadOnlyRequiredTransaction() throws Exception {
        assertReadOnlyRequired(StatsServiceImpl.class.getMethod(
                "getStatsScope", StatsScopeBO.class));
    }

    @Test
    void assetScopeUsesReadOnlyRequiredTransaction() throws Exception {
        assertReadOnlyRequired(WalletServiceImpl.class.getMethod(
                "getAssetScope", WalletScopeBO.class));
    }

    private static void assertReadOnlyRequired(Method method) {
        Transactional transactional = method.getAnnotation(Transactional.class);
        assertTrue(transactional != null, method.getName() + " 必须有 @Transactional");
        assertTrue(transactional.readOnly(), method.getName() + " 必须 readOnly=true");
        assertTrue(transactional.propagation() == Propagation.REQUIRED,
                method.getName() + " 必须 REQUIRED（获得真实一致读事务）");
    }
}
