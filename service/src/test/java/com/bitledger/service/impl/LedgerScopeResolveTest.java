package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 范围账本解析单元测试（Mockito mock Mapper，不连库）。
 * <p>覆盖 ALL 每次重算、SELECTED 顺序保持/不会自动变 ALL、自选空/重复/非法/停用/不存在/非本人
 * 统一同一业务码且不泄露归属、ALL 零账本真空态与未登录拒绝。
 */
class LedgerScopeResolveTest {

    private static final long USER_ID = 1001L;
    private static final long OTHER_USER_ID = 1002L;

    private LedgerServiceImpl ledgerService;
    private LedgerMapper ledgerMapper;

    @BeforeEach
    void setUp() {
        ledgerService = new LedgerServiceImpl();
        ledgerMapper = Mockito.mock(LedgerMapper.class);
        inject(ledgerService, "ledgerMapper", ledgerMapper);
        inject(ledgerService, "walletMapper", Mockito.mock(WalletMapper.class));
        inject(ledgerService, "billMapper", Mockito.mock(BillMapper.class));
        LoginUserContext.set(new LoginUser(USER_ID, "scope_user"));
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

    private Ledger ledger(long id, long userId, String name, int status) {
        Ledger ledger = new Ledger();
        ledger.setId(id);
        ledger.setUserId(userId);
        ledger.setName(name);
        ledger.setStatus(status);
        return ledger;
    }

    @Test
    void allScopeResolvesEnabledLedgersAndNeverQueriesSelectedIds() {
        Ledger first = ledger(11L, USER_ID, "日常", 0);
        Ledger second = ledger(12L, USER_ID, "旅行", 0);
        when(ledgerMapper.selectList(any())).thenReturn(Arrays.asList(first, second));

        List<Ledger> result = ledgerService.resolveReadableLedgerScope("ALL", null);

        assertEquals(Arrays.asList(first, second), result);
        verify(ledgerMapper, never()).selectByIds(anyCollection());
    }

    @Test
    void allScopeWithZeroLedgersReturnsEmptyWithoutFallback() {
        when(ledgerMapper.selectList(any())).thenReturn(Collections.emptyList());

        List<Ledger> result = ledgerService.resolveReadableLedgerScope("ALL", Collections.emptyList());

        assertTrue(result.isEmpty());
    }

    @Test
    void selectedScopeKeepsRequestOrderAndDoesNotBecomeAll() {
        Ledger first = ledger(11L, USER_ID, "日常", 0);
        Ledger second = ledger(12L, USER_ID, "旅行", 0);
        // 模拟数据库不保证 IN 顺序：返回反序，服务层仍需按请求顺序输出
        when(ledgerMapper.selectByIds(anyCollection())).thenReturn(Arrays.asList(second, first));

        List<Ledger> result = ledgerService.resolveReadableLedgerScope(
                "SELECTED", Arrays.asList("11", "12"));

        assertEquals(Arrays.asList(first, second), result);
        verify(ledgerMapper, never()).selectList(any());
    }

    @Test
    void selectedInvalidCasesShareSameCodeWithoutOwnershipLeak() {
        // 空列表
        assertScopeInvalid("SELECTED", Collections.emptyList());
        // 空项
        assertScopeInvalid("SELECTED", Arrays.asList("11", " "));
        // 非法数字
        assertScopeInvalid("SELECTED", Arrays.asList("abc"));
        // 非正数
        assertScopeInvalid("SELECTED", Arrays.asList("0"));
        // 重复
        assertScopeInvalid("SELECTED", Arrays.asList("11", "11"));
        // 停用
        assertScopeInvalidSelectedRows(Collections.singletonList(ledger(11L, USER_ID, "停用", 1)),
                Collections.singletonList("11"));
        // 不存在（查询行数少于请求）
        assertScopeInvalidSelectedRows(Collections.emptyList(), Collections.singletonList("11"));
        // 非本人（数据库按主键能查到，但归属校验整组拒绝）
        assertScopeInvalidSelectedRows(Collections.singletonList(ledger(11L, OTHER_USER_ID, "他人", 0)),
                Collections.singletonList("11"));
    }

    @Test
    void allScopeWithNonEmptySelectedIdsIsRejected() {
        assertScopeInvalid("ALL", Arrays.asList("11"));
    }

    @Test
    void unknownScopeRejected() {
        assertScopeInvalid("all", null);
        assertScopeInvalid("SOME", null);
        assertScopeInvalid(null, null);
    }

    @Test
    void missingLoginUserRejected() {
        LoginUserContext.clear();
        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
                () -> ledgerService.resolveReadableLedgerScope("ALL", null));
        assertEquals(GlobalErrorCodeConstants.UNAUTHORIZED.getCode(), e.getCode());
    }

    private void assertScopeInvalid(String scope, List<String> ledgerIds) {
        ServiceException e = org.junit.jupiter.api.Assertions.assertThrows(ServiceException.class,
                () -> ledgerService.resolveReadableLedgerScope(scope, ledgerIds));
        assertEquals(ErrorCodeConstants.LEDGER_SCOPE_INVALID.getCode(), e.getCode());
    }

    private void assertScopeInvalidSelectedRows(List<Ledger> rows, List<String> ledgerIds) {
        when(ledgerMapper.selectByIds(anyCollection())).thenReturn(new ArrayList<>(rows));
        assertScopeInvalid("SELECTED", ledgerIds);
    }
}
