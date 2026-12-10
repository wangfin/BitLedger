package com.bitledger.service.impl;

import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.WalletScopeBO;
import com.bitledger.pojo.vo.WalletAssetScopeVO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 澶氳处鏈祫浜у垎缁?Service 鍗曞厓娴嬭瘯锛圡ockito mock Mapper/LedgerService锛屼笉杩炲簱锛夈€? * <p>瑕嗙洊涓€娆¤鍙栥€佽处鏈唴甯佺涓€鑷存墠鍑哄悎璁°€佹贩鍚?鏈煡甯佺淇濈暀鏄庣粏銆佸悓鍚嶉挶鍖呬笉鍚堝苟銆? * 闆惰处鏈湡绌烘€併€乷wner 鍙傛暟涓嬩紶銆? */
class WalletAssetScopeServiceTest {

    private static final long USER_ID = 940_001L;
    private static final long LEDGER_A = 940_010L;
    private static final long LEDGER_B = 940_011L;

    private WalletServiceImpl walletService;
    private WalletMapper walletMapper;
    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        walletService = new WalletServiceImpl();
        walletMapper = Mockito.mock(WalletMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(walletService, "walletMapper", walletMapper);
        inject(walletService, "billMapper", Mockito.mock(BillMapper.class));
        inject(walletService, "ledgerService", ledgerService);
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "asset_scope_user"));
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

    private Ledger ledger(long id, String name) {
        Ledger ledger = new Ledger();
        ledger.setId(id);
        ledger.setName(name);
        ledger.setStatus(0);
        return ledger;
    }

    private Wallet wallet(long id, long ledgerId, String name, String balance, String currency) {
        Wallet wallet = new Wallet();
        wallet.setId(id);
        wallet.setLedgerId(ledgerId);
        wallet.setName(name);
        wallet.setBalance(new BigDecimal(balance));
        wallet.setCurrency(currency);
        wallet.setType(11);
        wallet.setGroupType(1);
        wallet.setIcon("cash");
        return wallet;
    }

    private WalletScopeBO scope(String scope, List<String> ids) {
        WalletScopeBO bo = new WalletScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        return bo;
    }

    @Test
    void oneQueryGroupsByLedgerAndKeepsSameNameWalletsSeparate() {
        when(ledgerService.resolveReadableLedgerScope(eq("SELECTED"), any()))
                .thenReturn(Arrays.asList(ledger(LEDGER_A, "鏃ュ父"), ledger(LEDGER_B, "鏃呰")));
        Wallet a1 = wallet(1L, LEDGER_A, "鐜伴噾", "100.00", "CNY");
        Wallet a2 = wallet(2L, LEDGER_A, "鐜伴噾", "50.00", "CNY");
        Wallet b1 = wallet(3L, LEDGER_B, "鐜伴噾", "20.00", "CNY");
        Wallet b2 = wallet(4L, LEDGER_B, "缇庡厓", "10.00", "USD");
        when(walletMapper.selectListByLedgerIdsAndOwner(eq(USER_ID), eq(Arrays.asList(LEDGER_A, LEDGER_B))))
                .thenReturn(Arrays.asList(a1, a2, b1, b2));

        WalletAssetScopeVO result = walletService.getAssetScope(
                scope("SELECTED", Arrays.asList(String.valueOf(LEDGER_A), String.valueOf(LEDGER_B))));

        assertTrue(result.getSnapshot());
        assertEquals(Arrays.asList(String.valueOf(LEDGER_A), String.valueOf(LEDGER_B)), result.getLedgerIds());
        WalletAssetScopeVO.LedgerItem ledgerA = result.getLedgers().get(0);
        assertTrue(ledgerA.getAmountsAvailable());
        assertEquals("CNY", ledgerA.getCurrency());
        assertEquals(Collections.singletonList("CNY"), ledgerA.getCurrencies());
        assertEquals(0, new BigDecimal("150.00").compareTo(ledgerA.getTotalAsset()));
        assertEquals(0, BigDecimal.ZERO.compareTo(ledgerA.getTotalDebt()));
        assertEquals(0, new BigDecimal("150.00").compareTo(ledgerA.getNetAsset()));
        // 鍚屽悕閽卞寘鎸?ID 鐙珛淇濈暀锛屾湭鍚堝苟
        assertEquals(2, ledgerA.getGroups().get(0).getWallets().size());
        assertEquals("1", ledgerA.getGroups().get(0).getWallets().get(0).getId());
        assertEquals("2", ledgerA.getGroups().get(0).getWallets().get(1).getId());
        assertEquals(0, new BigDecimal("150.00").compareTo(ledgerA.getGroups().get(0).getSubtotal()));

        WalletAssetScopeVO.LedgerItem ledgerB = result.getLedgers().get(1);
        assertFalse(ledgerB.getAmountsAvailable());
        assertNull(ledgerB.getCurrency());
        assertEquals(Arrays.asList("CNY", "USD"), ledgerB.getCurrencies());
        assertNull(ledgerB.getTotalAsset());
        assertNull(ledgerB.getTotalDebt());
        assertNull(ledgerB.getNetAsset());
        assertNull(ledgerB.getGroups().get(0).getSubtotal());
        assertEquals(2, ledgerB.getGroups().get(0).getWallets().size());
        assertEquals("CNY", ledgerB.getGroups().get(0).getWallets().get(0).getCurrency());
        assertEquals("USD", ledgerB.getGroups().get(0).getWallets().get(1).getCurrency());
        // 涓€娆℃湁鐣屾煡璇紱娌℃湁閫愭湰鏌ヨ
        verify(walletMapper).selectListByLedgerIdsAndOwner(eq(USER_ID), eq(Arrays.asList(LEDGER_A, LEDGER_B)));
    }

    @Test
    void consistentNonCnyCurrencyYieldsPerLedgerTotalsWithoutConversion() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any()))
                .thenReturn(Collections.singletonList(ledger(LEDGER_A, "缇庡厓璐︽湰")));
        when(walletMapper.selectListByLedgerIdsAndOwner(eq(USER_ID), anyList()))
                .thenReturn(Collections.singletonList(wallet(1L, LEDGER_A, "缇庡厓", "30.00", "USD")));

        WalletAssetScopeVO result = walletService.getAssetScope(scope("ALL", null));

        WalletAssetScopeVO.LedgerItem item = result.getLedgers().get(0);
        assertTrue(item.getAmountsAvailable());
        assertEquals("USD", item.getCurrency());
        assertEquals(0, new BigDecimal("30.00").compareTo(item.getTotalAsset()));
        assertEquals(0, BigDecimal.ZERO.compareTo(item.getTotalDebt()));
    }

    @Test
    void nullOrBlankCurrencyMakesLedgerUnavailableButKeepsDetails() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any()))
                .thenReturn(Collections.singletonList(ledger(LEDGER_A, "鏈煡")));
        Wallet unknown = wallet(1L, LEDGER_A, "鏈煡甯佺", "30.00", null);
        when(walletMapper.selectListByLedgerIdsAndOwner(eq(USER_ID), anyList()))
                .thenReturn(Collections.singletonList(unknown));

        WalletAssetScopeVO result = walletService.getAssetScope(scope("ALL", null));

        WalletAssetScopeVO.LedgerItem item = result.getLedgers().get(0);
        assertFalse(item.getAmountsAvailable());
        assertNull(item.getCurrency());
        assertNull(item.getTotalAsset());
        assertEquals("鏈煡甯佺", item.getGroups().get(0).getWallets().get(0).getName());
        assertEquals(0, new BigDecimal("30.00").compareTo(
                item.getGroups().get(0).getWallets().get(0).getBalance()));
        assertNull(item.getGroups().get(0).getWallets().get(0).getCurrency());
    }

    @Test
    void zeroLedgersSkipsWalletQueryAndReturnsEmptySnapshot() {
        when(ledgerService.resolveReadableLedgerScope(eq("ALL"), any())).thenReturn(Collections.emptyList());

        WalletAssetScopeVO result = walletService.getAssetScope(scope("ALL", null));

        assertTrue(result.getLedgerIds().isEmpty());
        assertTrue(result.getLedgers().isEmpty());
        assertTrue(result.getSnapshot());
        verify(walletMapper, never()).selectListByLedgerIdsAndOwner(any(), anyList());
    }
}

