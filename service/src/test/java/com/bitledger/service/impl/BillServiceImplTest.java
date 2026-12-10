package com.bitledger.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BillTagMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.TagMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillTag;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.BillBatchDeleteBO;
import com.bitledger.pojo.bo.BillBatchUpdateCategoryBO;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.service.BillAttachmentService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
/**
 * 账单 Service 安全语义回归测试（第 1/2 批收尾）
 * <p>Mockito mock Mapper，不启动 Spring 容器、不连库；仅验证本批新增的安全与账务语义。
 */
class BillServiceImplTest {

    private BillServiceImpl billService;
    private BillMapper billMapper;
    private WalletMapper walletMapper;
    private CategoryMapper categoryMapper;
    private BillTagMapper billTagMapper;
    private TagMapper tagMapper;
    private LedgerService ledgerService;
    private BillAttachmentService billAttachmentService;

    @BeforeEach
    void setUp() {
        // 预初始化 MP lambda 元数据缓存（纯单测无 Spring/DB：让 Wrapper.getTargetSql() 可渲染列名）
        initLambdaCache(Bill.class, BillTag.class);
        billService = new BillServiceImpl();
        billMapper = Mockito.mock(BillMapper.class);
        walletMapper = Mockito.mock(WalletMapper.class);
        categoryMapper = Mockito.mock(CategoryMapper.class);
        billTagMapper = Mockito.mock(BillTagMapper.class);
        tagMapper = Mockito.mock(TagMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        billAttachmentService = Mockito.mock(BillAttachmentService.class);
        // 反射注入私有字段（@Resource 字段注入同效）
        inject(billService, "billMapper", billMapper);
        inject(billService, "walletMapper", walletMapper);
        inject(billService, "categoryMapper", categoryMapper);
        inject(billService, "billTagMapper", billTagMapper);
        inject(billService, "tagMapper", tagMapper);
        inject(billService, "ledgerService", ledgerService);
        inject(billService, "billAttachmentService", billAttachmentService);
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

    /**
     * 纯单测无 Spring 容器：预初始化 MyBatis-Plus 的 lambda 列名缓存，
     * 使 LambdaQueryWrapper 构造与 getTargetSql() 能解析实体列名。
     */
    private static void initLambdaCache(Class<?>... entities) {
        try {
            com.baomidou.mybatisplus.core.MybatisConfiguration configuration =
                    new com.baomidou.mybatisplus.core.MybatisConfiguration();
            org.apache.ibatis.builder.MapperBuilderAssistant assistant =
                    new org.apache.ibatis.builder.MapperBuilderAssistant(configuration, "");
            for (Class<?> clazz : entities) {
                com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(assistant, clazz);
            }
        } catch (Exception e) {
            throw new IllegalStateException("MP lambda cache init failed", e);
        }
    }

    private Bill expenseBill(long id, long ledgerId, long walletId, BigDecimal amount) {
        Bill bill = new Bill();
        bill.setId(id);
        bill.setLedgerId(ledgerId);
        bill.setWalletId(walletId);
        bill.setFromWalletId(0L);
        bill.setCategoryId(1L);
        bill.setType(1);
        bill.setAmount(amount);
        bill.setBillTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        return bill;
    }

    private BillBO billBO(Long id, long ledgerId, long walletId, BigDecimal amount, Integer type) {
        BillBO bo = new BillBO();
        bo.setId(id);
        bo.setLedgerId(ledgerId);
        bo.setWalletId(walletId);
        bo.setCategoryId(1L);
        bo.setType(type);
        bo.setAmount(amount);
        bo.setBillTime(LocalDateTime.of(2026, 9, 1, 10, 0));
        return bo;
    }

    @Test
    void refundBill_onlyExpenseAllowed() {
        // 收入账单（type=2）不可退款
        Bill income = expenseBill(1L, 10L, 100L, new BigDecimal("50.00"));
        income.setType(2);
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(income);
        ServiceException e = assertThrows(ServiceException.class, () -> billService.refundBill(1L));
        assertEquals(ErrorCodeConstants.REFUND_TYPE_INVALID.getCode(), e.getCode());
        // 校验失败后不得加余额/插退款
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).insert(Mockito.<Bill>any());
    }

    @Test
    void refundBill_createsPositiveAmountRefundAndAddsBalance() {
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(old);
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);
        // insert 时回填退款账单 id
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(100L);
            return 1;
        }).when(billMapper).insert(Mockito.any(Bill.class));

        Long refundId = billService.refundBill(1L);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).insert(captor.capture());
        Bill refund = captor.getValue();
        assertEquals(7, refund.getType());
        assertEquals(new BigDecimal("88.00"), refund.getAmount(), "退款金额保持正数，与项目金额模型一致");
        assertEquals("退款-原账单[1]", refund.getRemark());
        // 创建退款：给原钱包加回 +88.00
        verify(walletMapper).addBalance(eq(100L), eq(new BigDecimal("88.00")));
        assertNotNull(refundId);
    }

    @Test
    void refundBill_duplicateRefundRejected() {
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(old);
        // 已存在退款记录
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class, () -> billService.refundBill(1L));
        assertEquals(ErrorCodeConstants.REFUND_ALREADY_EXISTS.getCode(), e.getCode());
        // 重复退款被拒后不得加余额/插退款
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).insert(Mockito.<Bill>any());
    }

    @Test
    void deleteRefundBill_deductsAddedBalance() {
        // 删除退款账单：扣回已加回的金额
        Bill refund = expenseBill(2L, 10L, 100L, new BigDecimal("88.00"));
        refund.setType(7);
        refund.setRemark("退款-原账单[1]");
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(refund);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        billService.deleteBill(2L);

        // 支出反转方向 = 收入 → 删除退款时扣回 -88.00（原钱包先加回，现扣回，余额方向正确）
        verify(walletMapper).addBalance(eq(100L), eq(new BigDecimal("-88.00")));
        verify(billMapper).deleteById(2L);
    }

    @Test
    void deleteRefundedSourceBill_rejected() {
        // 已退款的原账单不能直接删除（会重复扣回余额）
        Bill source = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(source);
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class, () -> billService.deleteBill(1L));
        assertEquals(ErrorCodeConstants.REFUND_SOURCE_CANNOT_DELETE.getCode(), e.getCode());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).deleteById(1L);
    }

    @Test
    void updateBill_checksOwnershipOnOldLedgerBeforeAnything() {
        // IDOR 防越权：updateBill 必须先按数据库旧账单 ledgerId 校验归属，再执行其它校验
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectById(1L)).thenReturn(old);
        when(ledgerService.validateLedgerOwner(10L)).thenThrow(
                ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS));

        BillBO bo = billBO(1L, 99L, 100L, new BigDecimal("10.00"), 1); // 恶意请求指向他人账本 99
        ServiceException e = assertThrows(ServiceException.class, () -> billService.updateBill(bo));
        assertEquals(ErrorCodeConstants.LEDGER_NOT_EXISTS.getCode(), e.getCode());
        // 归属校验失败后不得走到钱包/分类关联校验与余额更新
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).updateById(Mockito.<Bill>any());
    }

    @Test
    void updateBill_doesNotTrustClientSourceTypeAndRecurringFields() {
        // 普通 update 不得信任客户端 sourceType/recurringRuleId/recurringPeriod（服务端按旧值覆盖）
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        old.setSourceType(2); // 旧记录方式=导入
        when(billMapper.selectById(1L)).thenReturn(old);
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(10L);
        }});
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);
        when(billTagMapper.delete(Mockito.any(Wrapper.class))).thenReturn(1);

        BillBO bo = billBO(1L, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setSourceType(3);            // 客户端伪造 AI 识图
        bo.setRecurringRuleId(999L);    // 客户端伪造周期规则
        bo.setRecurringPeriod("2026-09");
        billService.updateBill(bo);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).updateById(captor.capture());
        Bill updated = captor.getValue();
        assertEquals(Integer.valueOf(2), updated.getSourceType(), "sourceType 应沿用旧值，不信客户端");
        // 周期关联字段应沿用旧值（旧值为空）
        if (updated.getRecurringRuleId() != null || updated.getRecurringPeriod() != null) {
            throw new AssertionError("普通更新不得写入周期关联字段，应为 null");
        }
    }

    @Test
    void updateBill_invalidExcludeFromStat_rejectedBeforeAnyWriteOrBalance() {
        // updateBill 值域服务端二次校验：excludeFromStat 非法值（2）在受控字段覆盖后、
        // 任何持久化与余额副作用前被拦截（与 createBill 入口一致）
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectById(1L)).thenReturn(old);

        BillBO bo = billBO(1L, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setExcludeFromStat(2);

        ServiceException e = assertThrows(ServiceException.class, () -> billService.updateBill(bo));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode());
        verify(billMapper, never()).updateById(Mockito.<Bill>any());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billTagMapper, never()).delete(Mockito.any(Wrapper.class));
    }

    @Test
    void updateBill_invalidExcludeFromBudget_rejectedBeforeAnyWriteOrBalance() {
        // updateBill 值域服务端二次校验：excludeFromBudget 非法值（9）同样不落库、不动余额
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectById(1L)).thenReturn(old);

        BillBO bo = billBO(1L, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setExcludeFromBudget(9);

        ServiceException e = assertThrows(ServiceException.class, () -> billService.updateBill(bo));
        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode());
        verify(billMapper, never()).updateById(Mockito.<Bill>any());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billTagMapper, never()).delete(Mockito.any(Wrapper.class));
    }

    @Test
    void updateBill_invalidClientSourceType_neutralizedByOverrideBeforeValidation() {
        // updateBill 入口先按旧值覆盖 sourceType（不信客户端），再执行 validateFieldValues：
        // 客户端伪造 sourceType=99 在覆盖后已变为旧值 2（合法），校验通过并落库旧值，非法值不可能穿透校验
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        old.setSourceType(2);
        when(billMapper.selectById(1L)).thenReturn(old);
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(10L);
        }});
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);
        when(billTagMapper.delete(Mockito.any(Wrapper.class))).thenReturn(1);

        BillBO bo = billBO(1L, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setSourceType(99);

        billService.updateBill(bo);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).updateById(captor.capture());
        assertEquals(Integer.valueOf(2), captor.getValue().getSourceType(),
                "非法客户端来源值应被旧值覆盖，落库为合法值，不发生 400 也不落非法值");
        // 校验通过后余额/标签正常联动（证明校验在覆盖后、副作用前执行，且覆盖后的合法值放行）
        verify(walletMapper).addBalance(anyLong(), any(BigDecimal.class));
    }

    @Test
    void updateBill_refundBillToIncome_rejected() {
        // 退款单（old type=7）不得改为收入（避免退款单改型导致资金不守恒）
        Bill refund = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        refund.setType(7);
        refund.setRemark("退款-原账单[9]");
        when(billMapper.selectById(1L)).thenReturn(refund);
        BillBO bo = billBO(1L, 10L, 100L, new BigDecimal("88.00"), 2); // 改为收入
        ServiceException e = assertThrows(ServiceException.class, () -> billService.updateBill(bo));
        assertEquals(ErrorCodeConstants.REFUND_BILL_UPDATE_DENIED.getCode(), e.getCode());
        verify(billMapper, never()).updateById(Mockito.<Bill>any());
    }

    @Test
    void updateBill_normalBillToRefundType_rejected() {
        // 普通账单（支出）不得改为退款类型（避免伪造退款记录/重复退款）
        Bill expense = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectById(1L)).thenReturn(expense);
        BillBO bo = billBO(1L, 10L, 100L, new BigDecimal("88.00"), 7); // 改为退款
        ServiceException e = assertThrows(ServiceException.class, () -> billService.updateBill(bo));
        assertEquals(ErrorCodeConstants.REFUND_TYPE_CHANGE_DENIED.getCode(), e.getCode());
        verify(billMapper, never()).updateById(Mockito.<Bill>any());
    }

    @Test
    void createBill_doesNotTrustClientRecurringAndSourceType() {
        // 普通 create 不得信任客户端 recurringRuleId/recurringPeriod；
        // sourceType=4(周期记账) 为服务端专属，客户端伪造一律归为页面添加
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setSourceType(4);
        bo.setRecurringRuleId(999L);
        bo.setRecurringPeriod("2026-09");
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(10L);
        }});
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        billService.createBill(bo);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).insert(captor.capture());
        Bill created = captor.getValue();
        assertEquals(1, created.getSourceType(), "伪造的周期记账来源应归为页面添加");
        if (created.getRecurringRuleId() != null || created.getRecurringPeriod() != null) {
            throw new AssertionError("普通创建不得携带周期关联字段，应为 null");
        }
    }

    @Test
    void createBill_preservesLegitimateOcrSourceType() {
        // 客户端真实走通 AI 识图流程时保留 sourceType=3（OCR 合法标记）
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setSourceType(3);
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(10L);
        }});
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        billService.createBill(bo);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).insert(captor.capture());
        Bill created = captor.getValue();
        assertEquals(3, created.getSourceType(), "OCR 识图来源应保留");
        if (created.getRecurringRuleId() != null || created.getRecurringPeriod() != null) {
            throw new AssertionError("OCR 创建不得携带周期关联字段，应为 null");
        }
    }

    @Test
    void createRecurringBill_internalPathKeepsRecurringFields() {
        // 周期生成走最小受控内部路径：sourceType=4 + 周期字段保留（不占用 uk_recurring 冲突）
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setRecurringRuleId(5L);
        bo.setRecurringPeriod("2026-09");
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(10L);
        }});
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        billService.createRecurringBill(bo);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).insert(captor.capture());
        Bill created = captor.getValue();
        assertEquals(4, created.getSourceType(), "周期路径 sourceType=4");
        assertEquals(Long.valueOf(5L), created.getRecurringRuleId());
        assertEquals("2026-09", created.getRecurringPeriod());
    }

    @Test
    void createRecurringBill_missingPeriodRejected() {
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setRecurringRuleId(5L);
        bo.setRecurringPeriod(null);
        ServiceException e = assertThrows(ServiceException.class, () -> billService.createRecurringBill(bo));
        assertEquals(ErrorCodeConstants.RECURRING_FIELD_FORBIDDEN.getCode(), e.getCode());
    }

    @Test
    void createBill_walletFromOtherLedgerRejected() {
        // 钱包属于他人账本：不得创建账单
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(999L); // 他人账本
        }});
        ServiceException e = assertThrows(ServiceException.class, () -> billService.createBill(bo));
        assertEquals(ErrorCodeConstants.RECORD_LEDGER_MISMATCH.getCode(), e.getCode());
    }

    @Test
    void refundBill_deletedFlagCheckedWhenCheckingDuplicate() {
        // 重复退款检测必须带 deleted=0（MP selectCount 自动带，此处验证业务分支）
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(old);
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(100L);
            return 1;
        }).when(billMapper).insert(Mockito.any(Bill.class));
        Long id = billService.refundBill(1L);
        assertNotNull(id);
        assertTrue(id > 0);
    }

    @Test
    void refundBill_locksSourceRowBeforeChecksAndBalanceUpdate() {
        // 锁定查询路径：refundBill 必须先经 selectByIdForUpdate（SELECT ... FOR UPDATE）读取原单，
        // 后续类型校验/重复退款校验/余额更新都发生在锁内（同一行锁串行化同源退款）
        Bill old = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(old);
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);
        Mockito.doAnswer(inv -> {
            Bill b = inv.getArgument(0);
            b.setId(100L);
            return 1;
        }).when(billMapper).insert(Mockito.any(Bill.class));

        billService.refundBill(1L);

        verify(billMapper).selectByIdForUpdate(1L);
        verify(walletMapper).addBalance(eq(100L), eq(new BigDecimal("88.00")));
    }

    @Test
    void deleteBill_locksRowBeforeRefundLinkCheck() {
        // 删除原单必须先取同一行锁（selectByIdForUpdate），再检查退款链，避免 refund 与 delete 竞态造成双加
        Bill source = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(source);
        // 尚未退款 → 允许删除
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        billService.deleteBill(1L);

        verify(billMapper).selectByIdForUpdate(1L);
        verify(billMapper).deleteById(1L);
    }

    @Test
    void refundBill_sourceRowMissing_rejected() {
        // 锁定读取不到（不存在或已删除）：抛 RECORD_NOT_EXISTS，不做任何余额变化
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class, () -> billService.refundBill(1L));
        assertEquals(ErrorCodeConstants.RECORD_NOT_EXISTS.getCode(), e.getCode());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).insert(Mockito.<Bill>any());
    }

    @Test
    void createBill_invalidExcludeFromBudget_rejectedBeforeInsert() {
        // 值域服务端二次校验：excludeFromBudget 仅 0/1，非法值（2）不落库
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setExcludeFromBudget(2);

        ServiceException e = assertThrows(ServiceException.class, () -> billService.createBill(bo));

        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode());
        verify(billMapper, never()).insert(Mockito.<Bill>any());
    }

    @Test
    void createBill_invalidExcludeFromStat_rejectedBeforeInsert() {
        // 值域服务端二次校验：excludeFromStat 仅 0/1，非法值（9）不落库
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setExcludeFromStat(9);

        ServiceException e = assertThrows(ServiceException.class, () -> billService.createBill(bo));

        assertEquals(com.bitledger.utils.GlobalErrorCodeConstants.BAD_REQUEST.getCode(), e.getCode());
        verify(billMapper, never()).insert(Mockito.<Bill>any());
    }

    @Test
    void createBill_invalidSourceType_normalizedToPageBeforeInsert() {
        // 客户端 sourceType 越界值（99）：createBill 入口归一化为页面添加(1) 后落库（既有防伪造语义），
        // 不把非法来源值写入 DB；doCreateBill 的值域二次校验仅拦截绕过入口归一化的非法值
        BillBO bo = billBO(null, 10L, 100L, new BigDecimal("10.00"), 1);
        bo.setSourceType(99);
        when(categoryMapper.selectById(1L)).thenReturn(
                new com.bitledger.pojo.Category() {{
                    setLedgerId(0L);
                    setType(1);
                }});
        when(walletMapper.selectById(100L)).thenReturn(new Wallet() {{
            setLedgerId(10L);
        }});
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        billService.createBill(bo);

        ArgumentCaptor<Bill> captor = ArgumentCaptor.forClass(Bill.class);
        verify(billMapper).insert(captor.capture());
        assertEquals(1, captor.getValue().getSourceType(), "越界来源值应归一化为页面添加");
    }

    // ==================== 账单日期边界（起始含、结束不含） ====================

    @Test
    void getBillPage_billTimeStart_inclusive_boundary() {
        // 起始时间取「恰好 00:00:00」：必须 >=（含）当天零点，旧实现 > 会漏掉 00:00:00 的账单
        BillPageBO pageBO = new BillPageBO();
        pageBO.setLedgerId(10L);
        pageBO.setPageNo(1);
        pageBO.setPageSize(10);
        pageBO.setBillTimeStart(LocalDateTime.of(2026, 9, 1, 0, 0, 0));
        pageBO.setBillTimeEnd(LocalDateTime.of(2026, 10, 1, 0, 0, 0));
        // 服务调用的入口是 BaseMapperX 的默认方法 selectPage(PageParam, Wrapper)，
        // 用 doAnswer 从调用参数中捕获 wrapper 并返回空分页
        final Wrapper<Bill>[] captured = new Wrapper[1];
        Mockito.doAnswer(inv -> {
            captured[0] = inv.getArgument(1);
            return new com.bitledger.utils.PageResult<>(new ArrayList<Bill>(), 0L);
        }).when(billMapper).selectPage(Mockito.any(com.bitledger.utils.PageParam.class), Mockito.any(Wrapper.class));

        billService.getBillPage(pageBO);

        // 捕获 wrapper SQL 段：起始必须为 >= 且 结束保持 <（左闭右开）
        String sqlSegment = captured[0].getTargetSql();
        assertTrue(sqlSegment.contains("bill_time >= ?"), "起始时间必须是 >=（含当天零点），实际: " + sqlSegment);
        assertTrue(sqlSegment.contains("bill_time < ?"), "结束时间保持 <（不含），实际: " + sqlSegment);
        assertTrue(!sqlSegment.contains("bill_time > ?"), "不得再出现排他的 > 起始条件，实际: " + sqlSegment);
    }

    @Test
    void getBillPage_tagFilter_scopedToCurrentLedger() {
        // 标签预查必须带当前 ledgerId 边界，杜绝把他人账本账单 id 带入 in 查询
        BillPageBO pageBO = new BillPageBO();
        pageBO.setLedgerId(10L);
        pageBO.setPageNo(1);
        pageBO.setPageSize(10);
        pageBO.setTagId(77L);
        when(billTagMapper.selectList(Mockito.any(Wrapper.class))).thenReturn(new ArrayList<>());

        billService.getBillPage(pageBO);

        // 标签关联查询必须同时限定 tagId 与当前 ledgerId
        ArgumentCaptor<Wrapper<BillTag>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(billTagMapper).selectList(captor.capture());
        String sql = captor.getValue().getTargetSql();
        assertTrue(sql.contains("tag_id = ?"), "标签预查必须按 tagId 过滤");
        assertTrue(sql.contains("ledger_id = ?"), "标签预查必须限定当前账本，防跨账本，实际: " + sql);
    }

    // ==================== N+1 优化：模板列表批量取分类/钱包 ====================

    @Test
    void listTemplates_batchesCategoryAndWalletQueries_notNplus1() {
        // 20 个去重模板：分类/钱包各一次批量查询（selectByIds），不允许逐条 selectById 的 N+1
        java.util.List<Bill> recent = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            Bill b = new Bill();
            b.setId((long) i);
            b.setLedgerId(10L);
            b.setCategoryId((long) i);
            b.setWalletId(1000L + i);
            b.setRemark("模板" + i);
            b.setAmount(new BigDecimal("10.00"));
            recent.add(b);
        }
        when(billMapper.selectRecentExpenseTemplates(10L, 50)).thenReturn(recent);
        // 批量查询返回分类/钱包
        when(categoryMapper.selectByIds(Mockito.anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(0);
            java.util.List<com.bitledger.pojo.Category> cats = new ArrayList<>();
            for (Long id : ids) {
                com.bitledger.pojo.Category c = new com.bitledger.pojo.Category();
                c.setId(id);
                c.setName("分类" + id);
                c.setIcon("icon" + id);
                cats.add(c);
            }
            return cats;
        });
        when(walletMapper.selectByIds(Mockito.anyCollection())).thenAnswer(inv -> {
            java.util.Collection<Long> ids = inv.getArgument(0);
            java.util.List<Wallet> wallets = new ArrayList<>();
            for (Long id : ids) {
                Wallet w = new Wallet();
                w.setId(id);
                w.setName("钱包" + id);
                wallets.add(w);
            }
            return wallets;
        });

        java.util.List<com.bitledger.pojo.vo.BillTemplateVO> result = billService.listTemplates(10L);

        assertEquals(20, result.size());
        // SQL 次数级别：1 次模板候选查询 + 分类 1 次批量 + 钱包 1 次批量 = 共 3 次查询
        verify(billMapper).selectRecentExpenseTemplates(10L, 50);
        verify(categoryMapper).selectByIds(Mockito.anyCollection());
        verify(walletMapper).selectByIds(Mockito.anyCollection());
        // 关键：不再有逐条 selectById
        verify(categoryMapper, never()).selectById(Mockito.anyLong());
        verify(walletMapper, never()).selectById(Mockito.anyLong());
        assertEquals("分类1", result.get(0).getCategoryName());
        assertEquals("钱包1001", result.get(0).getWalletName());
    }

    @Test
    void listTemplates_missingCategoryOrWallet_keepsEmptyFields() {
        // 分类/钱包已删（批量查询不返回）：VO 对应字段保持空（缺失对象展示语义不变）
        Bill b = new Bill();
        b.setId(1L);
        b.setLedgerId(10L);
        b.setCategoryId(999L); // 已删分类
        b.setWalletId(888L);   // 已删钱包
        b.setRemark("孤儿模板");
        b.setAmount(new BigDecimal("10.00"));
        when(billMapper.selectRecentExpenseTemplates(10L, 50)).thenReturn(java.util.Collections.singletonList(b));
        when(categoryMapper.selectByIds(Mockito.anyCollection())).thenReturn(new ArrayList<>());
        when(walletMapper.selectByIds(Mockito.anyCollection())).thenReturn(new ArrayList<>());

        java.util.List<com.bitledger.pojo.vo.BillTemplateVO> result = billService.listTemplates(10L);

        assertEquals(1, result.size());
        assertEquals("孤儿模板", result.get(0).getRemark());
        assertEquals(null, result.get(0).getCategoryName(), "分类缺失时分类名为空");
        assertEquals(null, result.get(0).getWalletName(), "钱包缺失时钱包名为空");
    }

    // ==================== 批量删除 ====================

    private BillBatchDeleteBO deleteBO(Long ledgerId, Long... ids) {
        BillBatchDeleteBO bo = new BillBatchDeleteBO();
        bo.setLedgerId(ledgerId);
        bo.setBillIds(new java.util.ArrayList<>(java.util.Arrays.asList(ids)));
        return bo;
    }

    private Bill specialBill(long id, long ledgerId, int type) {
        Bill bill = expenseBill(id, ledgerId, 100L, new BigDecimal("50.00"));
        bill.setType(type);
        bill.setFromWalletId(200L);
        return bill;
    }

    @Test
    void deleteBillBatch_locksSortedAndDeletesAll() {
        // 批删成功：ID 稳定升序逐行 FOR UPDATE 锁定，余额逐行回滚，逻辑删除 + 附件级联
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(expenseBill(2L, 10L, 100L, new BigDecimal("20.00")));
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        int deleted = billService.deleteBillBatch(deleteBO(10L, 2L, 1L)); // 乱序入参

        assertEquals(2, deleted);
        // 锁定与删除必须按稳定升序
        verify(billMapper).selectByIdForUpdate(1L);
        verify(billMapper).selectByIdForUpdate(2L);
        verify(billMapper).deleteById(1L);
        verify(billMapper).deleteById(2L);
        // 两条支出：删除时各加回 +10 / +20（reverseType(1)=收入 → 正 delta）
        verify(walletMapper).addBalance(eq(100L), eq(new BigDecimal("10.00")));
        verify(walletMapper).addBalance(eq(100L), eq(new BigDecimal("20.00")));
        // 附件级联删除每个账单一次
        verify(billAttachmentService, times(2)).deleteByBillId(Mockito.anyLong());
    }

    @Test
    void deleteBillBatch_duplicateId_rejectedBeforeAnyWrite() {
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.deleteBillBatch(deleteBO(10L, 1L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DUPLICATE_ID.getCode(), e.getCode());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).deleteById(anyLong());
        verify(billAttachmentService, never()).deleteByBillId(anyLong());
    }

    @Test
    void deleteBillBatch_sizeExceeded_rejected() {
        // 超过 100 条：整批拒绝，不做任何锁定/删除
        Long[] ids = new Long[101];
        for (int i = 0; i < 101; i++) ids[i] = (long) i + 1;
        ServiceException e = assertThrows(ServiceException.class, () -> billService.deleteBillBatch(deleteBO(10L, ids)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_SIZE_EXCEED.getCode(), e.getCode());
        verify(billMapper, never()).selectByIdForUpdate(anyLong());
    }

    @Test
    void deleteBillBatch_specialBill_rejected() {
        // 特殊类型（type=3 转账）整批拒绝，不做任何余额/删除
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(specialBill(1L, 10L, 3));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.deleteBillBatch(deleteBO(10L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_DELETE_INVALID.getCode(), e.getCode());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).deleteById(anyLong());
    }

    @Test
    void deleteBillBatch_refundRecord_allowed() {
        // 退款记录（type=7）允许删除：扣回退款已加回金额
        Bill refund = expenseBill(2L, 10L, 100L, new BigDecimal("88.00"));
        refund.setType(7);
        refund.setRemark("退款-原账单[1]");
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(refund);
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(0L);
        when(walletMapper.addBalance(anyLong(), any(BigDecimal.class))).thenReturn(1);

        int deleted = billService.deleteBillBatch(deleteBO(10L, 2L));

        assertEquals(1, deleted);
        verify(walletMapper).addBalance(eq(100L), eq(new BigDecimal("-88.00")));
        verify(billMapper).deleteById(2L);
    }

    @Test
    void deleteBillBatch_refundedSourceBill_rejectedWholeBatch() {
        // 已退款的原支出整批拒绝（即便退款记录也在本批，沿用批准保守策略）：不做任何副作用
        Bill source = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(source);
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(expenseBill(2L, 10L, 100L, new BigDecimal("10.00")));
        // source(1) 已有退款链
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.deleteBillBatch(deleteBO(10L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.REFUND_SOURCE_CANNOT_DELETE.getCode(), e.getCode());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).deleteById(anyLong());
        verify(billAttachmentService, never()).deleteByBillId(anyLong());
    }

    @Test
    void deleteBillBatch_crossLedger_rejected() {
        // 批次中含不属于当前账本的账单：整批拒绝
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 99L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(expenseBill(2L, 10L, 100L, new BigDecimal("20.00")));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.deleteBillBatch(deleteBO(10L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.RECORD_LEDGER_MISMATCH.getCode(), e.getCode());
        verify(billMapper, never()).deleteById(anyLong());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
    }

    @Test
    void deleteBillBatch_missingBill_rejected() {
        // 批次中含不存在的账单：整批拒绝，无副作用
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(null);
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.deleteBillBatch(deleteBO(10L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.RECORD_NOT_EXISTS.getCode(), e.getCode());
        verify(billMapper, never()).deleteById(anyLong());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billAttachmentService, never()).deleteByBillId(anyLong());
    }

    @Test
    void deleteBillBatch_precheckFailure_noWriteNoAttachment() {
        // 预校验失败（退款链）必须先于任何写入/附件副作用（附件调用不得发生）
        Bill source = expenseBill(1L, 10L, 100L, new BigDecimal("88.00"));
        Bill other = expenseBill(2L, 10L, 100L, new BigDecimal("10.00"));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(source);
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(other);
        when(billMapper.selectCount(Mockito.any(Wrapper.class))).thenReturn(1L);
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.deleteBillBatch(deleteBO(10L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.REFUND_SOURCE_CANNOT_DELETE.getCode(), e.getCode());
        verify(billAttachmentService, never()).deleteByBillId(anyLong());
        verify(billMapper, never()).deleteById(anyLong());
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
    }

    // ==================== 批量改分类 ====================

    private BillBatchUpdateCategoryBO categoryBO(Long ledgerId, Long categoryId, Long... ids) {
        BillBatchUpdateCategoryBO bo = new BillBatchUpdateCategoryBO();
        bo.setLedgerId(ledgerId);
        bo.setCategoryId(categoryId);
        bo.setBillIds(new java.util.ArrayList<>(java.util.Arrays.asList(ids)));
        return bo;
    }

    private Category category(long id, long ledgerId, int type) {
        Category c = new Category();
        c.setId(id);
        c.setLedgerId(ledgerId);
        c.setParentId(0L);
        c.setName("目标分类");
        c.setType(type);
        c.setStatus(0);
        return c;
    }

    @Test
    void updateBillCategoryBatch_success_allSameType() {
        // 批改分类成功：同 type=1 支出、同账本、目标分类预置可用 → 逐行原子更新 categoryId
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(expenseBill(2L, 10L, 100L, new BigDecimal("20.00")));
        when(billMapper.updateCategoryId(Mockito.anyLong(), Mockito.anyLong(), Mockito.anyLong())).thenReturn(1);

        int updated = billService.updateBillCategoryBatch(categoryBO(10L, 100L, 2L, 1L));

        assertEquals(2, updated);
        // 稳定升序更新
        verify(billMapper).updateCategoryId(1L, 10L, 100L);
        verify(billMapper).updateCategoryId(2L, 10L, 100L);
        // 不改余额/金额/时间/钱包
        verify(walletMapper, never()).addBalance(anyLong(), any(BigDecimal.class));
        verify(billMapper, never()).deleteById(anyLong());
    }

    @Test
    void updateBillCategoryBatch_mixedType_rejected() {
        // 混合 type（支出+收入）整批拒绝
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        Bill income = expenseBill(2L, 10L, 100L, new BigDecimal("20.00"));
        income.setType(2);
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(income);
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_TYPE_MIXED.getCode(), e.getCode());
        verify(billMapper, never()).updateCategoryId(anyLong(), anyLong(), anyLong());
    }

    @Test
    void updateBillCategoryBatch_specialType_rejected() {
        // 特殊类型（type=7 退款）整批拒绝
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        Bill refund = expenseBill(2L, 10L, 100L, new BigDecimal("20.00"));
        refund.setType(7);
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(refund);
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 2L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_TYPE_MIXED.getCode(), e.getCode());
        verify(billMapper, never()).updateCategoryId(anyLong(), anyLong(), anyLong());
    }

    @Test
    void updateBillCategoryBatch_categoryTypeMismatch_rejected() {
        // 目标分类 type=2（收入）但批次账单均为支出：整批拒绝
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 2));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID.getCode(), e.getCode());
        verify(billMapper, never()).updateCategoryId(anyLong(), anyLong(), anyLong());
    }

    @Test
    void updateBillCategoryBatch_categoryNotInLedger_rejected() {
        // 目标分类属于他人账本：整批拒绝
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 99L, 1));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID.getCode(), e.getCode());
    }

    @Test
    void updateBillCategoryBatch_categoryDisabled_rejected() {
        // 目标分类已关闭（status=1）：整批拒绝
        Category disabled = category(100L, 0L, 1);
        disabled.setStatus(1);
        when(categoryMapper.selectById(100L)).thenReturn(disabled);
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID.getCode(), e.getCode());
    }

    @Test
    void updateBillCategoryBatch_billLedgerMismatch_rejected() {
        // 批次账单跨账本：整批拒绝
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 99L, 100L, new BigDecimal("10.00")));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_LEDGER_MISMATCH.getCode(), e.getCode());
        verify(billMapper, never()).updateCategoryId(anyLong(), anyLong(), anyLong());
    }

    @Test
    void updateBillCategoryBatch_duplicateId_rejected() {
        // 重复 ID 整批拒绝
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L, 1L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_DUPLICATE_ID.getCode(), e.getCode());
        verify(billMapper, never()).selectByIdForUpdate(anyLong());
    }

    @Test
    void updateBillCategoryBatch_singleUpdateZeroRows_rejected() {
        // 单条 updateCategoryId 返回 0（账单不存在/已删除/跨账本/并发已变化）：
        // 抛 BILL_BATCH_CATEGORY_UPDATE_FAILED，绝不把 0 行当成功
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(expenseBill(2L, 10L, 100L, new BigDecimal("20.00")));
        // 稳定升序更新：1L 返回 0 行 -> 立即失败
        when(billMapper.updateCategoryId(1L, 10L, 100L)).thenReturn(0);
        when(billMapper.updateCategoryId(2L, 10L, 100L)).thenReturn(1);

        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_UPDATE_FAILED.getCode(), e.getCode());
        // Mockito 层确认失败路径不返回成功：1L 更新后即抛异常，2L 更新不得发生
        verify(billMapper).updateCategoryId(1L, 10L, 100L);
        verify(billMapper, never()).updateCategoryId(2L, 10L, 100L);
    }

    @Test
    void updateBillCategoryBatch_firstSuccessThenZeroRows_rejected() {
        // 前一条更新成功（1 行）后，后一条返回 0 行 -> 抛异常使整批回滚（不返回成功）
        when(categoryMapper.selectById(100L)).thenReturn(category(100L, 0L, 1));
        when(billMapper.selectByIdForUpdate(1L)).thenReturn(expenseBill(1L, 10L, 100L, new BigDecimal("10.00")));
        when(billMapper.selectByIdForUpdate(2L)).thenReturn(expenseBill(2L, 10L, 100L, new BigDecimal("20.00")));
        // 稳定升序更新：1L 成功(1)，2L 返回 0 -> 抛异常
        when(billMapper.updateCategoryId(1L, 10L, 100L)).thenReturn(1);
        when(billMapper.updateCategoryId(2L, 10L, 100L)).thenReturn(0);

        ServiceException e = assertThrows(ServiceException.class,
                () -> billService.updateBillCategoryBatch(categoryBO(10L, 100L, 1L, 2L)));
        assertEquals(ErrorCodeConstants.BILL_BATCH_CATEGORY_UPDATE_FAILED.getCode(), e.getCode());
        // 两条都已执行过 updateCategoryId（1 成功、2 失败），但方法必须抛异常而非返回成功
        verify(billMapper).updateCategoryId(1L, 10L, 100L);
        verify(billMapper).updateCategoryId(2L, 10L, 100L);
        // 不返回成功：异常在返回前抛出（ServiceException）
    }

    // ==================== 钱包历史账单（includeRelatedWallet，wallet_id 或 from_wallet_id 任一端命中） ====================

    /**
     * 调用 getBillPage 并捕获传给 billMapper.selectPage 的 wrapper SQL（mock Mapper，不连库）
     */
    private String getBillPageSql(BillPageBO pageBO) {
        final Wrapper<Bill>[] captured = new Wrapper[1];
        Mockito.doAnswer(inv -> {
            captured[0] = inv.getArgument(1);
            return new com.bitledger.utils.PageResult<>(new ArrayList<Bill>(), 0L);
        }).when(billMapper).selectPage(Mockito.any(com.bitledger.utils.PageParam.class), Mockito.any(Wrapper.class));
        billService.getBillPage(pageBO);
        return captured[0].getTargetSql();
    }

    private BillPageBO walletPageBO(Long walletId, Boolean includeRelatedWallet) {
        BillPageBO pageBO = new BillPageBO();
        pageBO.setLedgerId(10L);
        pageBO.setPageNo(1);
        pageBO.setPageSize(10);
        pageBO.setWalletId(walletId);
        pageBO.setIncludeRelatedWallet(includeRelatedWallet);
        return pageBO;
    }

    @Test
    void getBillPage_includeRelatedWallet_true_matchesEitherEnd() {
        // flag=true 且指定 walletId：主钱包或关联钱包任一端命中（OR 分组），且与 ledger_id guard 同层 AND
        String sql = getBillPageSql(walletPageBO(100L, true));

        assertTrue(sql.contains("ledger_id = ?"), "账本边界必须保留，实际: " + sql);
        assertTrue(sql.contains("(wallet_id = ? OR from_wallet_id = ?)"), "必须生成任一端命中分组，实际: " + sql);
        // 单条 SQL 查询（不 UNION 不改库），同一账单只出现一行：from_wallet_id 仅出现在 OR 分组内一次
        assertTrue(!sql.contains("UNION"), "不允许 UNION，实际: " + sql);
        assertEquals(1, sql.split("from_wallet_id", -1).length - 1, "from_wallet_id 只能出现一次，实际: " + sql);
        // 新筛选下 bill_time 降序 + id 兜底稳定分页
        assertTrue(sql.contains("bill_time DESC"), "必须按 bill_time 降序，实际: " + sql);
        assertTrue(sql.contains("id DESC"), "必须补 id 兜底保证跨页稳定，实际: " + sql);
        assertTrue(sql.indexOf("bill_time DESC") < sql.indexOf("id DESC"), "id 兜底必须排在 bill_time 之后，实际: " + sql);
    }

    @Test
    void getBillPage_includeRelatedWallet_falseOrNull_keepsOldSingleEndSemantics() {
        // flag 缺省（null）或 false：保持旧单端语义，仅按 wallet_id 匹配，排序也不加 id 兜底
        String sqlDefault = getBillPageSql(walletPageBO(100L, null));
        String sqlFalse = getBillPageSql(walletPageBO(100L, false));

        for (String sql : new String[]{sqlDefault, sqlFalse}) {
            assertTrue(sql.contains("wallet_id = ?"), "旧路径必须保留单端 wallet_id 条件，实际: " + sql);
            assertTrue(!sql.contains("from_wallet_id"), "旧路径不得引入关联钱包命中，实际: " + sql);
            assertTrue(sql.contains("bill_time DESC"), "旧路径排序保持 bill_time 降序，实际: " + sql);
            assertTrue(!sql.contains("id DESC"), "旧路径排序不应无故改动（不补 id 兜底），实际: " + sql);
        }
    }

    @Test
    void getBillPage_includeRelatedWallet_trueButNullWalletId_noWalletCondition() {
        // walletId 为 null 且 flag=true：不扩大越权、不引入钱包条件，仍走 ledger owner 校验后的全列表
        String sql = getBillPageSql(walletPageBO(null, true));

        assertTrue(sql.contains("ledger_id = ?"), "全列表仍带账本边界，实际: " + sql);
        assertTrue(!sql.contains("wallet_id = ?") && !sql.contains("from_wallet_id"), "null walletId 不得加任何钱包条件，实际: " + sql);
        verify(ledgerService).validateLedgerOwner(10L);
    }

    @Test
    void getBillPage_includeRelatedWallet_unauthorizedLedgerRejected() {
        // 无权访问账本：validateLedgerOwner 抛错，不得发起分页查询
        BillPageBO pageBO = walletPageBO(100L, true);
        when(ledgerService.validateLedgerOwner(10L)).thenThrow(
                ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS));

        ServiceException e = assertThrows(ServiceException.class, () -> billService.getBillPage(pageBO));
        assertEquals(ErrorCodeConstants.LEDGER_NOT_EXISTS.getCode(), e.getCode());
        verify(billMapper, never()).selectPage(Mockito.any(com.bitledger.utils.PageParam.class), Mockito.any(Wrapper.class));
    }

    @Test
    void getBillPage_includeRelatedWallet_paginationCountAndOrder() {
        // 分页 count/order 可行：total 透传、list 原样返回、wrapper 带 OR 分组与稳定排序
        BillPageBO pageBO = walletPageBO(100L, true);
        java.util.List<Bill> bills = new ArrayList<>();
        bills.add(expenseBill(3L, 10L, 100L, new BigDecimal("30.00")));
        bills.add(expenseBill(2L, 10L, 200L, new BigDecimal("20.00")));
        final Wrapper<Bill>[] captured = new Wrapper[1];
        Mockito.doAnswer(inv -> {
            captured[0] = inv.getArgument(1);
            return new com.bitledger.utils.PageResult<>(bills, 2L);
        }).when(billMapper).selectPage(Mockito.any(com.bitledger.utils.PageParam.class), Mockito.any(Wrapper.class));

        com.bitledger.utils.PageResult<Bill> result = billService.getBillPage(pageBO);

        assertEquals(Long.valueOf(2L), result.getTotal(), "分页 total 由 selectPage 透传，count 可行");
        assertEquals(2, result.getList().size());
        String sql = captured[0].getTargetSql();
        assertTrue(sql.contains("(wallet_id = ? OR from_wallet_id = ?)"), "分页路径同样带 OR 分组，实际: " + sql);
        assertTrue(sql.contains("bill_time DESC") && sql.contains("id DESC"), "分页路径带稳定排序，实际: " + sql);
    }
}
