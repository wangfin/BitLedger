package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.LedgerBO;
import com.bitledger.pojo.bo.LedgerReorderBO;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账本 Service 同名、归属与排序语义回归测试
 * 覆盖：原名更新（排除自身）、同用户重名拒绝、不同用户可同名、update 按数据库旧账本校验归属、
 * 单项 sort 兼容/冲突、整组重排只写变化行与旧快照/重复/停用/跨用户拒绝。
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

    private Ledger ledger(long id, long userId, String name, int sort, int status) {
        Ledger l = ledger(id, userId, name);
        l.setSort(sort);
        l.setStatus(status);
        return l;
    }

    private LedgerBO bo(Long id, String name) {
        LedgerBO bo = new LedgerBO();
        bo.setId(id);
        bo.setName(name);
        bo.setStatus(0);
        return bo;
    }

    private LedgerReorderBO reorderBO(List<Ledger> ledgers, List<Long> order) {
        LedgerReorderBO bo = new LedgerReorderBO();
        List<LedgerReorderBO.ExpectedSort> expected = new ArrayList<>();
        for (Ledger ledger : ledgers) {
            LedgerReorderBO.ExpectedSort item = new LedgerReorderBO.ExpectedSort();
            item.setId(ledger.getId());
            item.setSort(ledger.getSort());
            expected.add(item);
        }
        bo.setExpected(expected);
        bo.setOrder(order);
        return bo;
    }

    private void assertConflict(LedgerReorderBO bo) {
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.reorderLedgers(bo));
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), e.getCode());
    }

    @Test
    void updateLedger_withSameNameAllowsSelf() {
        // 原名更新（不改名）：唯一性校验必须排除自身，不抛名称重复
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常"));
        ledgerService.updateLedger(bo(1L, "日常"));
        verify(ledgerMapper).updateById(any(Ledger.class));
    }

    @Test
    void updateLedger_withDuplicateNameRejected() {
        // 同用户重名拒绝：改名为他人已有账本名称时报 LEDGER_NAME_EXISTS
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常"));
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
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "旅行"));
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        ledgerService.updateLedger(bo(1L, "旅行"));
        verify(ledgerMapper).updateById(any(Ledger.class));
    }

    @Test
    void updateLedger_checksOwnershipOnOldRecord() {
        // update 按数据库旧账本校验归属：他人账本不可改（非本人抛 FORBIDDEN）
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 99L, "他人账本"));
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.updateLedger(bo(1L, "改名")));
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
        verify(ledgerMapper, never()).updateById(Mockito.<Ledger>any());
    }

    @Test
    void updateLedger_notExistsRejected() {
        // 账本不存在抛 LEDGER_NOT_EXISTS
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(null);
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

    @Test
    void updateLedger_withoutSortKeepsSort() {
        // 普通编辑不传 sort：不得写入 null 覆盖库内排序
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常", 5, 0));
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        LedgerBO bo = bo(1L, "日常改");
        bo.setSort(null);
        ledgerService.updateLedger(bo);

        ArgumentCaptor<Ledger> captor = ArgumentCaptor.forClass(Ledger.class);
        verify(ledgerMapper).updateById(captor.capture());
        assertNull(captor.getValue().getSort());
    }

    @Test
    void updateLedger_withMatchingSortIsCompatible() {
        // 旧整对象携带库内当前 sort：兼容且不重复写排序
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常", 5, 0));
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        LedgerBO bo = bo(1L, "日常改");
        bo.setSort(5);
        ledgerService.updateLedger(bo);

        ArgumentCaptor<Ledger> captor = ArgumentCaptor.forClass(Ledger.class);
        verify(ledgerMapper).updateById(captor.capture());
        assertNull(captor.getValue().getSort());
    }

    @Test
    void updateLedger_withChangedSortWithoutExpectedRejected() {
        // 显式改 sort 但无 expectedSort：旧页面/过时顺序，拒绝且不写
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常", 5, 0));
        LedgerBO bo = bo(1L, "日常");
        bo.setSort(6);
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.updateLedger(bo));
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), e.getCode());
        verify(ledgerMapper, never()).updateById(Mockito.<Ledger>any());
    }

    @Test
    void updateLedger_withChangedSortWrongExpectedRejected() {
        // expectedSort 与库内旧值不一致：拒绝且不写
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常", 5, 0));
        LedgerBO bo = bo(1L, "日常");
        bo.setSort(6);
        bo.setExpectedSort(4);
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.updateLedger(bo));
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), e.getCode());
        verify(ledgerMapper, never()).updateById(Mockito.<Ledger>any());
    }

    @Test
    void updateLedger_withChangedSortCorrectExpectedAllowed() {
        // 显式改 sort 且 expectedSort 匹配库内旧值：允许写入新排序
        when(ledgerMapper.selectByIdForUpdate(1L)).thenReturn(ledger(1L, 1L, "日常", 5, 0));
        when(ledgerMapper.selectOne(any(Wrapper.class))).thenReturn(null);
        LedgerBO bo = bo(1L, "日常改");
        bo.setSort(6);
        bo.setExpectedSort(5);
        ledgerService.updateLedger(bo);

        ArgumentCaptor<Ledger> captor = ArgumentCaptor.forClass(Ledger.class);
        verify(ledgerMapper).updateById(captor.capture());
        assertEquals(6, captor.getValue().getSort());
    }

    @Test
    void reorderLedgers_onlyUpdatesChangedRows() {
        // 目标顺序 [id1, id3, id2]：id1 保持 1 不变，id3 3->2、id2 2->3 才写
        Ledger l1 = ledger(1L, 1L, "l1", 1, 0);
        Ledger l3 = ledger(3L, 1L, "l3", 3, 0);
        Ledger l2 = ledger(2L, 1L, "l2", 2, 0);
        when(ledgerMapper.selectByUserIdForUpdate(1L)).thenReturn(List.of(l1, l3, l2));
        when(ledgerMapper.updateSortIfExpected(anyLong(), anyLong(), anyInt(), anyInt())).thenReturn(1);

        ledgerService.reorderLedgers(reorderBO(List.of(l1, l3, l2), List.of(1L, 3L, 2L)));

        verify(ledgerMapper, never()).updateSortIfExpected(eq(1L), anyLong(), anyInt(), anyInt());
        verify(ledgerMapper).updateSortIfExpected(3L, 1L, 2, 3);
        verify(ledgerMapper).updateSortIfExpected(2L, 1L, 3, 2);
    }

    @Test
    void reorderLedgers_rejectsStaleSnapshot() {
        // 快照 sort 与库内不一致：整批拒绝，不写任何行
        Ledger l1 = ledger(1L, 1L, "l1", 1, 0);
        Ledger l2 = ledger(2L, 1L, "l2", 2, 0);
        when(ledgerMapper.selectByUserIdForUpdate(1L)).thenReturn(List.of(l1, l2));
        LedgerReorderBO bo = reorderBO(List.of(l1, l2), List.of(1L, 2L));
        bo.getExpected().get(0).setSort(99);

        assertConflict(bo);
        verify(ledgerMapper, never()).updateSortIfExpected(anyLong(), anyLong(), anyInt(), anyInt());
    }

    @Test
    void reorderLedgers_rejectsDuplicateMissingDisabledOrForeign() {
        Ledger l1 = ledger(1L, 1L, "l1", 1, 0);
        Ledger l2 = ledger(2L, 1L, "l2", 2, 0);
        when(ledgerMapper.selectByUserIdForUpdate(1L)).thenReturn(List.of(l1, l2));

        // 目标顺序重复
        assertConflict(reorderBO(List.of(l1, l2), List.of(1L, 1L)));
        // 目标顺序缺失
        assertConflict(reorderBO(List.of(l1, l2), List.of(1L)));
        // 快照缺少一个启用项
        assertConflict(reorderBO(List.of(l1), List.of(1L, 2L)));
        // 快照包含停用/跨用户/不存在的编号（不在当前用户启用集合中）
        assertConflict(reorderBO(List.of(l1, l2, ledger(3L, 1L, "disabled", 99, 1)), List.of(1L, 2L, 3L)));
        assertConflict(reorderBO(List.of(l1, l2, ledger(4L, 2L, "foreign", 1, 0)), List.of(1L, 2L, 4L)));
        assertConflict(reorderBO(List.of(l1, l2, ledger(999L, 1L, "missing", 0, 0)), List.of(1L, 2L, 999L)));
        // 快照编号重复
        LedgerReorderBO duplicateExpected = reorderBO(List.of(l1, l2), List.of(1L, 2L));
        duplicateExpected.getExpected().add(duplicateExpected.getExpected().get(0));
        assertConflict(duplicateExpected);

        verify(ledgerMapper, never()).updateSortIfExpected(anyLong(), anyLong(), anyInt(), anyInt());
    }

    @Test
    void reorderLedgers_emptyActiveGroupSucceeds() {
        // 无启用账本且快照/目标均为空：合法 no-op
        when(ledgerMapper.selectByUserIdForUpdate(1L)).thenReturn(List.of());
        ledgerService.reorderLedgers(reorderBO(List.of(), List.of()));
        verify(ledgerMapper, never()).updateSortIfExpected(anyLong(), anyLong(), anyInt(), anyInt());
    }

}
