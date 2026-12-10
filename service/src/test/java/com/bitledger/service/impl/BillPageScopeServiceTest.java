package com.bitledger.service.impl;

import com.bitledger.mapper.BillMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.BillPageScopeBO;
import com.bitledger.pojo.vo.BillPageScopeItemVO;
import com.bitledger.pojo.vo.BillPageScopeWalletVO;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BillPageScopeServiceTest {

    private BillServiceImpl service;
    private BillMapper billMapper;
    private LedgerService ledgerService;
    private Long ledgerId;
    private Long sourceWalletId;

    @BeforeEach
    void setUp() throws Exception {
        service = new BillServiceImpl();
        billMapper = mock(BillMapper.class);
        ledgerService = mock(LedgerService.class);
        inject("billMapper", billMapper);
        inject("ledgerService", ledgerService);

        ledgerId = com.bitledger.service.WechatWalletMergeMapping.DAILY_LEDGER_ID;
        sourceWalletId = com.bitledger.service.WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID;
        Ledger ledger = new Ledger();
        ledger.setId(ledgerId);
        ledger.setName("scope-test");
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), anyList()))
                .thenReturn(List.of(ledger));
        LoginUserContext.set(new LoginUserContext.LoginUser(80001L, "scope-test"));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void firstPageKeepsSameNameWalletIdentitiesAndFlagsOnlyArchivedMergeSource() {
        BillPageScopeItemVO first = item("100", LocalDateTime.parse("2026-12-05T12:00:00.123456"));
        BillPageScopeItemVO second = item("99", LocalDateTime.parse("2026-12-05T12:00:00.123456"));
        when(billMapper.selectScopeBillPage(anyList(), eq(80001L), any(), eq(null), eq(null),
                eq(null), eq(null), eq(2), eq(2))).thenReturn(List.of(first, second));
        when(billMapper.countScopeWalletFilter(anyList(), eq(80001L), any())).thenReturn(1);
        when(billMapper.selectScopeBillTags(anyList(), anyList(), eq(80001L))).thenReturn(List.of());

        BillPageScopeWalletVO archived = wallet(sourceWalletId, 1);
        BillPageScopeWalletVO enabledOld = wallet(sourceWalletId + 100, 0);
        BillPageScopeWalletVO target = wallet(
                com.bitledger.service.WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID, 0);
        BillPageScopeWalletVO ordinaryDisabled = wallet(sourceWalletId + 200, 1);
        when(billMapper.selectScopeBillWalletOptions(anyList(), eq(80001L)))
                .thenReturn(List.of(archived, enabledOld, target, ordinaryDisabled));
        when(billMapper.selectScopeBillCategoryOptions(anyList(), eq(80001L))).thenReturn(List.of());

        BillPageScopeBO bo = new BillPageScopeBO();
        bo.setScope("SELECTED");
        bo.setLedgerIds(List.of(String.valueOf(ledgerId)));
        bo.setPageSize(1);
        bo.setType(2);

        var result = service.getBillPageScope(bo);

        assertEquals(1, result.getList().size());
        assertTrue(result.getHasMore());
        assertNotNull(result.getNextCursor());
        assertEquals("2026-12-05T12:00:00.123456|100",
                new String(Base64.getUrlDecoder().decode(result.getNextCursor()), StandardCharsets.UTF_8));
        assertEquals(4, result.getWallets().size());
        assertEquals("微信", result.getWallets().get(0).getName());
        assertEquals("微信", result.getWallets().get(1).getName());
        assertEquals(List.of(String.valueOf(sourceWalletId), String.valueOf(sourceWalletId + 100),
                        String.valueOf(com.bitledger.service.WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID),
                        String.valueOf(sourceWalletId + 200)),
                result.getWallets().stream().map(BillPageScopeWalletVO::getId).toList());
        assertEquals(Boolean.TRUE, result.getWallets().get(0).getArchivedMergeSource());
        assertEquals(Boolean.FALSE, result.getWallets().get(1).getArchivedMergeSource());
        assertEquals(Boolean.FALSE, result.getWallets().get(2).getArchivedMergeSource());
        assertEquals(Boolean.FALSE, result.getWallets().get(3).getArchivedMergeSource());
        verify(billMapper).selectScopeBillPage(anyList(), eq(80001L), any(), eq(null), eq(null),
                eq(null), eq(null), eq(2), eq(2));
    }

    @Test
    void outOfScopeWalletFilterIsRejectedInsteadOfSilentlyDropped() {
        when(billMapper.countScopeWalletFilter(anyList(), eq(80001L), eq(90001L))).thenReturn(0);
        BillPageScopeBO bo = new BillPageScopeBO();
        bo.setScope("SELECTED");
        bo.setLedgerIds(List.of(String.valueOf(ledgerId)));
        bo.setWalletId("90001");

        ServiceException error = assertThrows(ServiceException.class, () -> service.getBillPageScope(bo));

        assertEquals(ErrorCodeConstants.BILL_SCOPE_FILTER_INVALID.getCode(), error.getCode());
    }

    @Test
    void zeroLedgerRangeReturnsEmptyWithoutIssuingAnEmptyInQuery() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(List.of());
        BillPageScopeBO bo = new BillPageScopeBO();
        bo.setScope("ALL");

        var result = service.getBillPageScope(bo);

        assertTrue(result.getList().isEmpty());
        assertTrue(result.getWallets().isEmpty());
        assertTrue(result.getCategories().isEmpty());
        verifyNoInteractions(billMapper);
    }

    private BillPageScopeItemVO item(String id, LocalDateTime time) {
        BillPageScopeItemVO item = new BillPageScopeItemVO();
        item.setId(id);
        item.setBillTime(time);
        item.setSourceType(2);
        item.setType(2);
        return item;
    }

    private BillPageScopeWalletVO wallet(Long id, int status) {
        BillPageScopeWalletVO wallet = new BillPageScopeWalletVO();
        wallet.setId(String.valueOf(id));
        wallet.setLedgerId(String.valueOf(ledgerId));
        wallet.setName("微信");
        wallet.setStatus(status);
        return wallet;
    }

    private void inject(String name, Object value) throws Exception {
        var field = BillServiceImpl.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(service, value);
    }
}
