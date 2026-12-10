package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BillTagMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.TagMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillPageScopeTagRow;
import com.bitledger.pojo.BillTag;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Tag;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.BillBatchDeleteBO;
import com.bitledger.pojo.bo.BillBatchUpdateCategoryBO;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.pojo.bo.BillPageScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.BillPageScopeCategoryVO;
import com.bitledger.pojo.vo.BillPageScopeItemVO;
import com.bitledger.pojo.vo.BillPageScopeTagVO;
import com.bitledger.pojo.vo.BillPageScopeVO;
import com.bitledger.pojo.vo.BillPageScopeWalletVO;
import com.bitledger.pojo.vo.BillDailyGroupVO;
import com.bitledger.pojo.vo.BillScopeDailyItemVO;
import com.bitledger.pojo.vo.BillTemplateVO;
import com.bitledger.pojo.vo.BillVO;
import com.bitledger.pojo.vo.ScopeDailyAggregateVO;
import com.bitledger.pojo.vo.ScopeLedgerVO;
import com.bitledger.service.BillService;
import com.bitledger.service.BillAttachmentService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.WechatWalletMergeMapping;
import com.bitledger.utils.BeanUtils;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.MoneyUtils;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 收支账单 Service 实现
 */
@Service
public class BillServiceImpl implements BillService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 类型：转账
     */
    private static final int TYPE_TRANSFER = 3;

    /**
     * 类型：借出
     */
    private static final int TYPE_LEND = 4;

    /**
     * 类型：借入
     */
    private static final int TYPE_BORROW = 5;

    /**
     * 类型：还款
     */
    private static final int TYPE_REPAY = 6;

    /**
     * 类型：退款（type=7，不算收支）
     */
    private static final int TYPE_REFUND = 7;

    /**
     * 记录方式：页面添加
     */
    private static final int SOURCE_TYPE_PAGE = 1;

    /**
     * 记录方式：AI 识图（客户端经 /ai/ocr-bill 真实走通识别后可保留该标记）
     */
    private static final int SOURCE_TYPE_OCR = 3;

    /**
     * 记录方式：周期记账（仅内部受控路径使用）
     */
    private static final int SOURCE_TYPE_RECURRING = 4;

    /**
     * 债务钱包类型：应收款
     */
    private static final int WALLET_TYPE_DEBT_RECEIVABLE = 62;

    /**
     * 债务钱包类型：应付款
     */
    private static final int WALLET_TYPE_DEBT_PAYABLE = 61;

    /**
     * 单账单标签数量上限
     */
    private static final int TAG_LIMIT = 5;

    /**
     * 批量操作单次账单数量上限
     */
    private static final int BATCH_LIMIT = 100;

    /**
     * 日期格式（日分组键，yyyy-MM-dd）
     */
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Resource
    private BillMapper billMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private BillTagMapper billTagMapper;

    @Resource
    private TagMapper tagMapper;

    @Resource
    private LedgerService ledgerService;

    @Resource
    private BillAttachmentService billAttachmentService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createBill(BillBO billBO) {
        // 普通账单创建：清除周期记账关联字段（防伪造占用 uk_recurring，周期只能走内部受控路径）；
        // sourceType 只保留页面添加(1)/AI识图(3) 两个客户端合法来源标记，其余一律归为页面添加，杜绝伪造"周期记账"等来源
        billBO.setRecurringRuleId(null);
        billBO.setRecurringPeriod(null);
        if (billBO.getSourceType() == null || billBO.getSourceType() != SOURCE_TYPE_OCR) {
            billBO.setSourceType(SOURCE_TYPE_PAGE);
        }
        return doCreateBill(billBO);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createImportedBill(BillBO billBO) {
        // 批量账单确认内部受控路径：保留导入来源标记；周期字段仍禁止客户端伪造
        billBO.setRecurringRuleId(null);
        billBO.setRecurringPeriod(null);
        billBO.setSourceType(2);
        return doCreateBill(billBO);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createRecurringBill(BillBO billBO) {
        // 周期记账内部受控路径：sourceType=4、recurringRuleId/recurringPeriod 由规则驱动覆盖，不信任调用方
        billBO.setSourceType(SOURCE_TYPE_RECURRING);
        if (billBO.getRecurringRuleId() == null || billBO.getRecurringPeriod() == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_FIELD_FORBIDDEN);
        }
        return doCreateBill(billBO);
    }

    /**
     * 账单创建公共执行体：校验关联 → 插入 → 标签 → 余额联动
     */
    private Long doCreateBill(BillBO billBO) {
        // 值域服务端二次校验（Controller @Valid 已拦第一道，这里防内部调用/绕过校验直接落非法值）：
        // excludeFromBudget/excludeFromStat 仅 0/1，sourceType 仅 1-5
        validateFieldValues(billBO);
        boolean special = isSpecialType(billBO.getType());
        if (special) {
            // 特殊类型（转账/借出/借入/还款）：校验两钱包/关联钱包，跳过分类校验，落库分类 0
            if (TYPE_TRANSFER == billBO.getType()) {
                validateTransfer(billBO.getLedgerId(), billBO.getWalletId(), billBO.getFromWalletId());
            } else {
                validateDebtBill(billBO.getLedgerId(), billBO.getWalletId(), billBO.getFromWalletId(), billBO.getType());
            }
            billBO.setCategoryId(0L);
        } else {
            // 收支：校验账本、钱包、分类存在及归属关系
            validateAssociated(billBO.getLedgerId(), billBO.getWalletId(), billBO.getCategoryId(), billBO.getType());
        }
        // 插入账单
        Bill bill = BeanUtil.toBean(billBO, Bill.class);
        billMapper.insert(bill);
        // 保存账单标签
        saveBillTags(bill.getId(), billBO.getLedgerId(), billBO.getTagIds());
        // 联动更新钱包余额：特殊类型两钱包按 delta 更新，收支支出减收入加
        if (special) {
            applyTwoWalletDelta(bill.getWalletId(), bill.getFromWalletId(), bill.getAmount(), bill.getType(), false);
        } else {
            updateWalletBalance(bill.getWalletId(), bill.getType(), bill.getAmount());
        }
        return bill.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateBill(BillBO billBO) {
        // 校验账单存在，并取出修改前的旧账单用于余额回滚
        Bill oldBill = validateBillExists(billBO.getId());
        // 第一步先按数据库旧账单的 ledgerId 校验归属，防止通过请求把账单迁移到他人账本上下文
        ledgerService.validateLedgerOwner(oldBill.getLedgerId());
        // 原账单两端只要引用本方案已归档旧钱包，任何更新（换端点/类别/备注等）都在回滚余额前拒绝
        validateBillWalletsNotArchived(oldBill);
        // 退款类型（type=7）为系统生成、余额方向特殊：禁止任何普通更新涉及旧 type=7 或新 type=7，
        // 避免退款单改型、重复退款和资金不守恒（退款单只能整体删除，退款记录只能走 refundBill 生成）
        if (oldBill.getType() != null && oldBill.getType() == TYPE_REFUND) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REFUND_BILL_UPDATE_DENIED);
        }
        if (billBO.getType() != null && billBO.getType() == TYPE_REFUND) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REFUND_TYPE_CHANGE_DENIED);
        }
        // 普通账单更新：服务端强制覆盖记录方式与周期关联字段（不信任客户端 sourceType/recurringRuleId/recurringPeriod）
        billBO.setSourceType(oldBill.getSourceType() == null ? SOURCE_TYPE_PAGE : oldBill.getSourceType());
        billBO.setRecurringRuleId(oldBill.getRecurringRuleId());
        billBO.setRecurringPeriod(oldBill.getRecurringPeriod());
        // 值域服务端二次校验：在构造/覆盖受控字段后、任何持久化与余额副作用前拦截非法值
        // （与 createBill 的 doCreateBill 入口一致，保证 excludeFromStat/excludeFromBudget/sourceType 所有入口一致）
        validateFieldValues(billBO);
        // 特殊类型与收支账单类型不可互改
        if (isSpecialType(oldBill.getType()) != isSpecialType(billBO.getType())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TRANSFER_TYPE_CHANGE_DENIED);
        }
        if (isSpecialType(billBO.getType())) {
            // 特殊类型更新：校验两钱包/关联钱包，回滚旧值两行 + 应用新值两行
            if (TYPE_TRANSFER == billBO.getType()) {
                validateTransfer(billBO.getLedgerId(), billBO.getWalletId(), billBO.getFromWalletId());
            } else {
                validateDebtBill(billBO.getLedgerId(), billBO.getWalletId(), billBO.getFromWalletId(), billBO.getType());
            }
            billBO.setCategoryId(0L);
            applyTwoWalletDelta(oldBill.getWalletId(), oldBill.getFromWalletId(), oldBill.getAmount(), oldBill.getType(), true);
            applyTwoWalletDelta(billBO.getWalletId(), billBO.getFromWalletId(), billBO.getAmount(), billBO.getType(), false);
        } else {
            // 校验账本、钱包、分类存在及归属关系
            validateAssociated(billBO.getLedgerId(), billBO.getWalletId(), billBO.getCategoryId(), billBO.getType());
            // 联动更新钱包余额：先回滚旧值影响，再应用新值影响
            updateBillWalletBalance(oldBill, billBO);
        }
        // 更新账单
        Bill update = BeanUtil.toBean(billBO, Bill.class);
        billMapper.updateById(update);
        // 先逻辑删旧标签关联，再重新保存账单标签
        billTagMapper.delete(new LambdaQueryWrapperX<BillTag>()
                .eq(BillTag::getBillId, billBO.getId()));
        saveBillTags(billBO.getId(), billBO.getLedgerId(), billBO.getTagIds());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteBill(Long id) {
        // 事务内先锁定账单行（SELECT ... FOR UPDATE）：对可能参与退款链的原账单同样先取同一行锁，
        // 再检查退款链，避免与 refundBill 竞态（refund 已加回余额而 delete 未察觉退款链 → 重复扣回）。
        Bill bill = lockBillRow(id);
        // 校验账单归属账本归属当前用户
        ledgerService.validateLedgerOwner(bill.getLedgerId());
        validateDeletable(bill);
        // 执行删除副作用（余额回滚 + 逻辑删除 + 附件提交后清理）
        applyDeleteSideEffects(bill);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public int deleteBillBatch(BillBatchDeleteBO batchBO) {
        Long ledgerId = batchBO.getLedgerId();
        List<Long> billIds = batchBO.getBillIds();
        // 服务端二次防御（Controller @Valid 已拦第一道）：非空/元素非空/数量上限；重复 ID 一律整批业务拒绝
        if (billIds == null || billIds.isEmpty()) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        for (Long id : billIds) {
            if (id == null) {
                throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
            }
        }
        if (billIds.size() > BATCH_LIMIT) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_SIZE_EXCEED);
        }
        Set<Long> distinct = new HashSet<>(billIds);
        if (distinct.size() != billIds.size()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_DUPLICATE_ID);
        }
        // 先校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 第一步：ID 稳定排序后逐行 FOR UPDATE 锁定（避免死锁，锁内完成所有预校验）
        List<Long> sortedIds = new ArrayList<>(billIds);
        sortedIds.sort(Long::compareTo);
        List<Bill> locked = new ArrayList<>(sortedIds.size());
        for (Long id : sortedIds) {
            Bill bill = billMapper.selectByIdForUpdate(id);
            if (bill == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
            }
            locked.add(bill);
        }
        // 第二步：全部预校验（不存在/跨账本/特殊类型/退款链/已退款原支出），任一失败整批拒绝，
        // 必须全部通过后才执行任何余额/删除/附件副作用，避免中途失败导致物理附件已删而 DB 回滚
        for (Bill bill : locked) {
            if (!Objects.equals(bill.getLedgerId(), ledgerId)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_LEDGER_MISMATCH);
            }
            validateBatchDeletable(bill);
        }
        // 第三步：逐行执行删除副作用（余额回滚 + 逻辑删除 + 附件提交后清理）
        for (Bill bill : locked) {
            applyDeleteSideEffects(bill);
        }
        return locked.size();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public int updateBillCategoryBatch(BillBatchUpdateCategoryBO batchBO) {
        Long ledgerId = batchBO.getLedgerId();
        List<Long> billIds = batchBO.getBillIds();
        Long categoryId = batchBO.getCategoryId();
        // 服务端二次防御（Controller @Valid 已拦第一道）：非空/元素非空/数量上限；重复 ID 一律整批业务拒绝
        if (billIds == null || billIds.isEmpty()) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        for (Long id : billIds) {
            if (id == null) {
                throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
            }
        }
        if (billIds.size() > BATCH_LIMIT) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_SIZE_EXCEED);
        }
        Set<Long> distinct = new HashSet<>(billIds);
        if (distinct.size() != billIds.size()) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_DUPLICATE_ID);
        }
        // 先校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验目标分类：预置（ledgerId=0）或当前账本私有、未删除启用、type 与批次账单类型一致
        Category category = categoryMapper.selectById(categoryId);
        if (category == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID);
        }
        if (!Objects.equals(category.getLedgerId(), 0L) && !Objects.equals(category.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID);
        }
        if (category.getStatus() != null && category.getStatus() != 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID);
        }
        // 第一步：ID 稳定排序后逐行 FOR UPDATE 锁定（避免死锁，锁内完成所有预校验）
        List<Long> sortedIds = new ArrayList<>(billIds);
        sortedIds.sort(Long::compareTo);
        List<Bill> locked = new ArrayList<>(sortedIds.size());
        for (Long id : sortedIds) {
            Bill bill = billMapper.selectByIdForUpdate(id);
            if (bill == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
            }
            locked.add(bill);
        }
        // 第二步：全部预校验（同账本、仅 type=1/2 收支、同批次同 type、目标分类 type 一致），
        // 任一失败整批拒绝，全部通过后才执行任何更新副作用
        Integer batchType = null;
        for (Bill bill : locked) {
            if (!Objects.equals(bill.getLedgerId(), ledgerId)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_LEDGER_MISMATCH);
            }
            if (bill.getType() == null || (bill.getType() != TYPE_EXPENSE && bill.getType() != TYPE_INCOME)) {
                // 特殊类型（3-7）整批拒绝
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_TYPE_MIXED);
            }
            if (batchType == null) {
                batchType = bill.getType();
            } else if (!Objects.equals(batchType, bill.getType())) {
                // 同批次类型混合整批拒绝
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_TYPE_MIXED);
            }
        }
        // 目标分类类型与批次账单类型一致（预置分类 ledgerId=0 或当前账本私有均已覆盖）
        if (!Objects.equals(category.getType(), batchType)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_INVALID);
        }
        // 第三步：只更新 categoryId（不动余额/金额/时间/钱包），原子更新带 ledgerId 守卫
        // 每条必须恰好影响 1 行：0 行表示账单不存在/已删除/跨账本/并发已变化，一律视为失败，
        // 抛业务异常使 REQUIRED 事务回滚整批，绝不把 0 行当成功继续后续
        for (Long id : sortedIds) {
            int rows = billMapper.updateCategoryId(id, ledgerId, categoryId);
            if (rows != 1) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_CATEGORY_UPDATE_FAILED);
            }
        }
        // 返回数必须等于请求（去重前已确认无重复）的 billIds 数量
        return billIds.size();
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Bill getBill(Long id) {
        Bill bill = billMapper.selectById(id);
        if (bill == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
        }
        // 校验账单归属账本归属当前用户
        ledgerService.validateLedgerOwner(bill.getLedgerId());
        return bill;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PageResult<Bill> getBillPage(BillPageBO pageBO) {
        // ledgerId 为空时智能回退到当前用户默认账本（最近创建），避免越权
        if (pageBO.getLedgerId() == null) {
            List<Ledger> ledgers = ledgerService.getLedgerList();
            if (ledgers == null || ledgers.isEmpty()) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS);
            }
            pageBO.setLedgerId(ledgers.get(0).getId());
        }
        // 有账本维度时校验账本归属
        ledgerService.validateLedgerOwner(pageBO.getLedgerId());
        // 按标签查账单：先查 bill_tag 得 billIds，再 in 查询（带当前账本边界，杜绝跨账本标签泄露/误命中）
        Long tagId = pageBO.getTagId();
        List<Long> filteredBillIds = null;
        if (tagId != null) {
            List<BillTag> billTags = billTagMapper.selectList(new LambdaQueryWrapperX<BillTag>()
                    .eq(BillTag::getTagId, tagId)
                    .eq(BillTag::getLedgerId, pageBO.getLedgerId()));
            filteredBillIds = new ArrayList<>();
            for (BillTag bt : billTags) {
                filteredBillIds.add(bt.getBillId());
            }
            // 无关联账单直接返回空分页，避免 in 空集合
            if (filteredBillIds.isEmpty()) {
                return new PageResult<>(new ArrayList<>(), 0L);
            }
        }
        LambdaQueryWrapperX<Bill> wrapper = new LambdaQueryWrapperX<Bill>()
                .eqIfPresent(Bill::getLedgerId, pageBO.getLedgerId())
                .eqIfPresent(Bill::getCategoryId, pageBO.getCategoryId())
                .eqIfPresent(Bill::getType, pageBO.getType())
                .likeIfPresent(Bill::getRemark, pageBO.getKeyword())
                .inIfPresent(Bill::getId, filteredBillIds);
        wrapper.ge(pageBO.getBillTimeStart() != null, Bill::getBillTime, pageBO.getBillTimeStart());
        wrapper.lt(pageBO.getBillTimeEnd() != null, Bill::getBillTime, pageBO.getBillTimeEnd());
        // 钱包筛选：includeRelatedWallet=true 且指定 walletId 时，主钱包/关联钱包任一端命中
        // （OR 分组与 ledger_id guard 同层 AND，同一账单只一行，不 UNION 不改库）；
        // 未指定 walletId 或 flag 非 true 时保持旧单端语义（仅 wallet_id 匹配，兼容 /bill/page?walletId）
        Long walletId = pageBO.getWalletId();
        boolean includeRelatedWallet = Boolean.TRUE.equals(pageBO.getIncludeRelatedWallet()) && walletId != null;
        if (includeRelatedWallet) {
            wrapper.and(w -> w.eq(Bill::getWalletId, walletId).or().eq(Bill::getFromWalletId, walletId));
            // 新筛选下 bill_time 降序 + id 兜底，保证跨页稳定；旧路径排序保持原样
            wrapper.orderByDesc(Bill::getBillTime).orderByDesc(Bill::getId);
        } else {
            wrapper.eqIfPresent(Bill::getWalletId, walletId);
            wrapper.orderByDesc(Bill::getBillTime);
        }
        return billMapper.selectPage(pageBO, wrapper);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<BillDailyGroupVO> getDailyGroup(Long ledgerId, String month) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        // 解析月份，格式非法抛统计时间范围异常
        YearMonth yearMonth;
        try {
            yearMonth = YearMonth.parse(month);
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 月起止左闭右开
        LocalDateTime monthStart = yearMonth.atDay(1).atStartOfDay();
        LocalDateTime nextMonthStart = yearMonth.plusMonths(1).atDay(1).atStartOfDay();
        // 查当月账单（左闭右开）
        List<Bill> bills = billMapper.selectList(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getLedgerId, ledgerId)
                .ge(Bill::getBillTime, monthStart)
                .lt(Bill::getBillTime, nextMonthStart));
        // 按 billTime 的日期分组（内存）
        Map<String, List<Bill>> groupMap = new LinkedHashMap<>();
        for (Bill bill : bills) {
            String dateKey = bill.getBillTime().toLocalDate().format(DATE_FORMATTER);
            groupMap.computeIfAbsent(dateKey, k -> new ArrayList<>()).add(bill);
        }
        // 组装每日分组 VO：当日支出/收入小计 + 账单列表
        List<BillDailyGroupVO> result = new ArrayList<>();
        for (List<Bill> dayBills : groupMap.values()) {
            // 当日按 billTime 倒序
            dayBills.sort(Comparator.comparing(Bill::getBillTime).reversed());
            BigDecimal dayExpense = BigDecimal.ZERO;
            BigDecimal dayIncome = BigDecimal.ZERO;
            for (Bill bill : dayBills) {
                // 不计入收支的账单跳过累加，但账单仍保留在列表（vo.setBills 用 dayBills）
                if (bill.getExcludeFromStat() != null && bill.getExcludeFromStat() == 1) {
                    continue;
                }
                BigDecimal amount = bill.getAmount() == null ? BigDecimal.ZERO : bill.getAmount();
                if (TYPE_EXPENSE == bill.getType()) {
                    dayExpense = dayExpense.add(amount);
                } else if (TYPE_INCOME == bill.getType()) {
                    dayIncome = dayIncome.add(amount);
                }
                // type=3/4/5/6 特殊类型：支出/收入两边都不计入，账单仍保留在列表
                // type=7 退款天然不计入（if/else if 不匹配支出/收入即忽略）
            }
            BillDailyGroupVO vo = new BillDailyGroupVO();
            vo.setDate(dayBills.get(0).getBillTime().toLocalDate().format(DATE_FORMATTER));
            vo.setDayExpense(MoneyUtils.priceScale(dayExpense));
            vo.setDayIncome(MoneyUtils.priceScale(dayIncome));
            vo.setBills(BeanUtils.toBeanList(dayBills, BillVO.class));
            result.add(vo);
        }
        // 外层按日倒序
        result.sort(Comparator.comparing(BillDailyGroupVO::getDate).reversed());
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public BillCalendarDayScopeVO getCalendarDayScope(BillCalendarDayScopeBO scopeBO) {
        // 统一从可信登录身份解析实际账本集合；ALL 每次重算，SELECTED 整组原子校验
        List<Ledger> ledgers = ledgerService.resolveReadableLedgerScope(scopeBO.getScope(), scopeBO.getLedgerIds());
        // 解析日期，格式非法抛统计时间范围异常（与旧接口一致的错误语义）
        LocalDate date;
        try {
            date = LocalDate.parse(scopeBO.getDate());
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
        // 当日左闭右开 [00:00:00, 次日 00:00:00)
        LocalDateTime start = date.atStartOfDay();
        LocalDateTime end = date.plusDays(1).atStartOfDay();
        int pageNo = scopeBO.getPageNo() == null ? 1 : scopeBO.getPageNo();
        int pageSize = scopeBO.getPageSize() == null ? 10 : scopeBO.getPageSize();
        // 仅新日端点：0 不是“不分页”，只接受显式 -1 或 1~100；同时防直接 service 调用绕过校验
        if (pageNo < 1 || (pageSize != PageParam.PAGE_SIZE_NONE && (pageSize < 1 || pageSize > 100))) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        BillCalendarDayScopeVO vo = new BillCalendarDayScopeVO();
        vo.setDate(scopeBO.getDate());
        vo.setScope(scopeBO.getScope());
        vo.setLedgerIds(toScopeLedgerIds(ledgers));
        vo.setLedgers(toScopeLedgerRefs(ledgers));
        vo.setPageNo(pageNo);
        vo.setPageSize(pageSize);
        if (ledgers.isEmpty()) {
            // 零账本真空态：不下发空 IN、不 fallback 到当前账本
            vo.setAmountsAvailable(true);
            vo.setDayExpense(MoneyUtils.priceScale(BigDecimal.ZERO));
            vo.setDayIncome(MoneyUtils.priceScale(BigDecimal.ZERO));
            vo.setTotal(0L);
            vo.setList(new ArrayList<>());
            return vo;
        }
        List<Long> ledgerIds = toLedgerIds(ledgers);
        // 仅显式 -1 表示不分页；偏移量用 long，避免合法 pageNo*limit 在 int 上溢出
        Integer limit = pageSize == PageParam.PAGE_SIZE_NONE ? null : pageSize;
        long offset = limit == null ? 0L : ((long) pageNo - 1L) * (long) limit;
        List<BillScopeDailyItemVO> list = billMapper.selectScopeDailyBillPage(
                ledgerIds, start, end, offset, limit);
        ScopeDailyAggregateVO aggregate = billMapper.selectScopeDailyAggregate(ledgerIds, start, end);
        // 全天小计与总数取聚合结果，不只算当前页；非人民币/未知币种时小计明确不可用
        boolean amountsAvailable = aggregate == null || aggregate.getNonCnyCount() == null
                || aggregate.getNonCnyCount() == 0;
        vo.setAmountsAvailable(amountsAvailable);
        if (aggregate == null) {
            vo.setTotal(0L);
            if (amountsAvailable) {
                vo.setDayExpense(MoneyUtils.priceScale(BigDecimal.ZERO));
                vo.setDayIncome(MoneyUtils.priceScale(BigDecimal.ZERO));
            }
        } else {
            vo.setTotal(aggregate.getTotal() == null ? 0L : aggregate.getTotal());
            if (amountsAvailable) {
                vo.setDayExpense(MoneyUtils.priceScale(aggregate.getDayExpense()));
                vo.setDayIncome(MoneyUtils.priceScale(aggregate.getDayIncome()));
            }
        }
        vo.setList(list == null ? new ArrayList<>() : list);
        return vo;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public BillPageScopeVO getBillPageScope(BillPageScopeBO scopeBO) {
        List<Ledger> ledgers = ledgerService.resolveReadableLedgerScope(scopeBO.getScope(), scopeBO.getLedgerIds());
        int pageSize = scopeBO.getPageSize() == null ? 10 : scopeBO.getPageSize();
        if (pageSize < 1 || pageSize > 100) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        LocalDateTime end = parseScopeBillTimeEnd(scopeBO.getBillTimeEnd());
        Long walletId = parseScopeFilterId(scopeBO.getWalletId());
        Long categoryId = parseScopeFilterId(scopeBO.getCategoryId());
        Long cursorId = null;
        LocalDateTime cursorTime = null;
        if (scopeBO.getCursor() != null && !scopeBO.getCursor().isBlank()) {
            String[] parts;
            try {
                String decoded = new String(Base64.getUrlDecoder().decode(scopeBO.getCursor()), StandardCharsets.UTF_8);
                parts = decoded.split("\\|", -1);
                if (parts.length != 2) throw new IllegalArgumentException();
                cursorTime = LocalDateTime.parse(parts[0]);
                cursorId = Long.parseLong(parts[1]);
                if (cursorId <= 0) throw new IllegalArgumentException();
            } catch (RuntimeException e) {
                throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
            }
        }

        BillPageScopeVO vo = new BillPageScopeVO();
        vo.setScope(scopeBO.getScope());
        vo.setLedgerIds(toScopeLedgerIds(ledgers));
        vo.setLedgers(toScopeLedgerRefs(ledgers));
        vo.setList(new ArrayList<>());
        vo.setHasMore(false);
        vo.setWallets(new ArrayList<>());
        vo.setCategories(new ArrayList<>());
        if (ledgers.isEmpty()) {
            if (walletId != null || categoryId != null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_SCOPE_FILTER_INVALID);
            }
            return vo;
        }

        List<Long> ledgerIds = toLedgerIds(ledgers);
        Long userId = LoginUserContext.getUserId();
        if (walletId != null && billMapper.countScopeWalletFilter(ledgerIds, userId, walletId) == 0
                || categoryId != null && billMapper.countScopeCategoryFilter(ledgerIds, userId, categoryId) == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_SCOPE_FILTER_INVALID);
        }

        List<BillPageScopeItemVO> rows = billMapper.selectScopeBillPage(
                ledgerIds, userId, end, cursorTime, cursorId, walletId, categoryId, scopeBO.getType(), pageSize + 1);
        boolean hasMore = rows.size() > pageSize;
        if (hasMore) rows = new ArrayList<>(rows.subList(0, pageSize));
        for (BillPageScopeItemVO item : rows) {
            item.setSourceTypeName(mapSourceTypeName(item.getSourceType()));
            String remark = item.getRemark() == null ? "" : item.getRemark();
            item.setIsRefund(remark.startsWith("退款-原账单"));
            if (Boolean.TRUE.equals(item.getIsRefund())) {
                int left = remark.indexOf('[');
                int right = remark.indexOf(']', left + 1);
                if (left >= 0 && right > left) {
                    try { item.setRelatedBillId(String.valueOf(Long.parseLong(remark.substring(left + 1, right)))); }
                    catch (NumberFormatException ignored) { }
                }
            }
        }
        vo.setList(rows);
        vo.setHasMore(hasMore);
        if (!rows.isEmpty()) {
            List<Long> billIds = rows.stream().map(item -> Long.valueOf(item.getId())).toList();
            Map<Long, List<BillPageScopeTagVO>> tagsByBill = new HashMap<>();
            for (BillPageScopeTagRow row : billMapper.selectScopeBillTags(billIds, ledgerIds, userId)) {
                BillPageScopeTagVO tag = new BillPageScopeTagVO();
                tag.setId(row.getId());
                tag.setLedgerId(row.getLedgerId());
                tag.setName(row.getName());
                tag.setCreateTime(row.getCreateTime());
                tagsByBill.computeIfAbsent(Long.valueOf(row.getBillId()), ignored -> new ArrayList<>()).add(tag);
            }
            for (BillPageScopeItemVO item : rows) {
                item.setTags(tagsByBill.getOrDefault(Long.valueOf(item.getId()), new ArrayList<>()));
            }
        }
        if (hasMore && !rows.isEmpty()) {
            BillPageScopeItemVO last = rows.get(rows.size() - 1);
            String value = last.getBillTime().toString() + "|" + last.getId();
            vo.setNextCursor(Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(value.getBytes(StandardCharsets.UTF_8)));
        }
        if (scopeBO.getCursor() == null || scopeBO.getCursor().isBlank()) {
            List<BillPageScopeWalletVO> wallets = billMapper.selectScopeBillWalletOptions(ledgerIds, userId);
            for (BillPageScopeWalletVO wallet : wallets) {
                wallet.setArchivedMergeSource(WechatWalletMergeMapping.isArchivedSource(
                        Long.valueOf(wallet.getLedgerId()), Long.valueOf(wallet.getId()), wallet.getStatus()));
            }
            vo.setWallets(wallets);
            vo.setCategories(billMapper.selectScopeBillCategoryOptions(ledgerIds, userId));
        }
        return vo;
    }

    private LocalDateTime parseScopeBillTimeEnd(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return LocalDateTime.parse(value,
                    DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT));
        } catch (DateTimeParseException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.STATS_TIME_RANGE_INVALID);
        }
    }

    private Long parseScopeFilterId(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            if (!value.matches("[1-9][0-9]*")) throw new NumberFormatException();
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_SCOPE_FILTER_INVALID);
        }
    }

    /**
     * 记录方式中文名映射（与账单列表既有文案保持一致）。
     */
    private String mapSourceTypeName(Integer sourceType) {
        if (sourceType == null) return "页面添加";
        switch (sourceType) {
            case 1: return "页面添加";
            case 2: return "导入";
            case 3: return "AI识图";
            case 4: return "周期记账";
            case 5: return "模板记账";
            default: return "未知";
        }
    }

    /**
     * 账本实体转 wire 字符串编号集合（保持服务层返回顺序）
     */
    private List<String> toScopeLedgerIds(List<Ledger> ledgers) {
        List<String> ids = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ids.add(String.valueOf(ledger.getId()));
        }
        return ids;
    }

    /**
     * 账本实体转账本引用出参（编号 + 名称）
     */
    private List<ScopeLedgerVO> toScopeLedgerRefs(List<Ledger> ledgers) {
        List<ScopeLedgerVO> refs = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ScopeLedgerVO ref = new ScopeLedgerVO();
            ref.setId(String.valueOf(ledger.getId()));
            ref.setName(ledger.getName());
            refs.add(ref);
        }
        return refs;
    }

    /**
     * 账本实体转长整型编号集合（仅用于 SQL 参数）
     */
    private List<Long> toLedgerIds(List<Ledger> ledgers) {
        List<Long> ids = new ArrayList<>(ledgers.size());
        for (Ledger ledger : ledgers) {
            ids.add(ledger.getId());
        }
        return ids;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long refundBill(Long id) {
        // 事务内先锁定原账单行（SELECT ... FOR UPDATE），保证同源退款与"删除原单"串行：
        // 后到并发请求在此阻塞，锁内完成类型/重复退款校验与余额更新，杜绝双加。
        Bill oldBill = lockBillRow(id);
        ledgerService.validateLedgerOwner(oldBill.getLedgerId());
        // 归档旧钱包的账单不得再退款写入；其它停用钱包保持原基线
        validateBillWalletsNotArchived(oldBill);
        // 仅允许"尚未退款的支出(type=1)"退款：禁止收入/转账/借还/退款(type=7)等其它类型
        if (oldBill.getType() == null || oldBill.getType() != TYPE_EXPENSE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REFUND_TYPE_INVALID);
        }
        // 禁止重复退款：查该原账单是否已被退款过（bill 表中存在 type=7 且 remark 匹配"退款-原账单[id]"的记录）
        Long existed = billMapper.selectCount(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getType, TYPE_REFUND)
                .eq(Bill::getLedgerId, oldBill.getLedgerId())
                .likeRight(Bill::getRemark, "退款-原账单[" + id + "]")
                .eq(Bill::getDeleted, false));
        if (existed != null && existed > 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.REFUND_ALREADY_EXISTS);
        }
        // 构造退款账单：type=7、amount 与项目金额模型一致保持正数、categoryId=0、billTime=now、remark=退款-原账单[id]
        Bill refund = new Bill();
        refund.setLedgerId(oldBill.getLedgerId());
        refund.setWalletId(oldBill.getWalletId());
        refund.setFromWalletId(0L);
        refund.setCategoryId(0L);
        refund.setType(TYPE_REFUND);
        refund.setAmount(oldBill.getAmount().abs());
        refund.setBillTime(LocalDateTime.now());
        refund.setRemark("退款-原账单[" + id + "]");
        refund.setSourceType(SOURCE_TYPE_PAGE);
        billMapper.insert(refund);
        // 创建退款给原钱包加回金额（delta = 原 amount.abs()）
        BigDecimal delta = oldBill.getAmount().abs();
        updateWalletBalanceByDelta(oldBill.getWalletId(), delta);
        return refund.getId();
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<BillTemplateVO> listTemplates(Long ledgerId) {
        ledgerService.validateLedgerOwner(ledgerId);
        List<Bill> recent = billMapper.selectRecentExpenseTemplates(ledgerId, 50);
        // remark 作为模板主键去重，保留首次出现（最新），最多 20 个模板
        List<Bill> templates = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Set<Long> categoryIds = new HashSet<>();
        Set<Long> walletIds = new HashSet<>();
        for (Bill b : recent) {
            if (b.getRemark() == null || !seen.add(b.getRemark())) {
                continue;
            }
            templates.add(b);
            categoryIds.add(b.getCategoryId());
            walletIds.add(b.getWalletId());
            if (templates.size() >= 20) break; // 最多 20 个模板
        }
        // 模板引用的分类/钱包一次批量查询（N+1 优化：MP 内置 selectByIds 替代逐条 selectById，自动带逻辑删除过滤），按 id 建 Map
        Map<Long, Category> categoryMap = new HashMap<>();
        for (Category c : categoryMapper.selectByIds(categoryIds)) {
            categoryMap.put(c.getId(), c);
        }
        Map<Long, Wallet> walletMap = new HashMap<>();
        for (Wallet w : walletMapper.selectByIds(walletIds)) {
            walletMap.put(w.getId(), w);
        }
        // 组装模板 VO：缺失对象保持旧语义（分类/钱包已删则字段留空）
        List<BillTemplateVO> result = new ArrayList<>();
        for (Bill b : templates) {
            BillTemplateVO vo = new BillTemplateVO();
            vo.setCategoryId(b.getCategoryId());
            vo.setWalletId(b.getWalletId());
            vo.setRemark(b.getRemark());
            vo.setAmount(b.getAmount());
            Category c = b.getCategoryId() == null ? null : categoryMap.get(b.getCategoryId());
            if (c != null) {
                vo.setCategoryName(c.getName());
                vo.setCategoryIcon(c.getIcon());
            }
            Wallet w = b.getWalletId() == null ? null : walletMap.get(b.getWalletId());
            if (w != null) vo.setWalletName(w.getName());
            result.add(vo);
        }
        return result;
    }

    private Bill validateBillExists(Long id) {
        // 账单不存在时抛出异常
        Bill bill = billMapper.selectById(id);
        if (bill == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
        }
        return bill;
    }

    /**
     * 校验账单字段值域：excludeFromBudget/excludeFromStat 仅允许 0/1；sourceType 仅允许 1-5。
     * <p>Bean Validation 在 Controller 已校验，此处为服务端二次防御（内部调用/绕过校验时非法值不落库）。
     */
    private void validateFieldValues(BillBO billBO) {
        if (billBO.getExcludeFromBudget() != null
                && billBO.getExcludeFromBudget() != 0 && billBO.getExcludeFromBudget() != 1) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        if (billBO.getExcludeFromStat() != null
                && billBO.getExcludeFromStat() != 0 && billBO.getExcludeFromStat() != 1) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
        if (billBO.getSourceType() != null
                && (billBO.getSourceType() < 1 || billBO.getSourceType() > 5)) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.BAD_REQUEST);
        }
    }

    /**
     * 锁定并读取账单行（SELECT ... FOR UPDATE），用于退款/删除原单等需要同源串行化的路径。
     * <p>必须在 REQUIRED 事务内调用；未取到锁时（锁超时/锁等待被中断等）由事务回滚，
     * 余额更新不会发生。
     */
    private Bill lockBillRow(Long id) {
        Bill bill = billMapper.selectByIdForUpdate(id);
        if (bill == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
        }
        return bill;
    }

    /**
     * 删除前置校验（单删/批删共用，抽取避免逻辑漂移）：
     * <ul>
     *   <li>已退款的原支出账单不得删除：退款账单已加回余额，直接删原单会造成重复扣回</li>
     * </ul>
     * 退款记录（type=7）允许删除；特殊类型（3-6）单删允许（两钱包回滚），批删另行保守拒绝；
     * 调用方须保证账单行已加锁且账本归属已校验。
     */
    private void validateDeletable(Bill bill) {
        if (bill.getType() != null && bill.getType() == TYPE_EXPENSE) {
            Long refunded = billMapper.selectCount(new LambdaQueryWrapperX<Bill>()
                    .eq(Bill::getType, TYPE_REFUND)
                    .eq(Bill::getLedgerId, bill.getLedgerId())
                    .likeRight(Bill::getRemark, "退款-原账单[" + bill.getId() + "]")
                    .eq(Bill::getDeleted, false));
            if (refunded != null && refunded > 0) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.REFUND_SOURCE_CANNOT_DELETE);
            }
        }
        // 已归档旧微信钱包参与的账单（尤其保留的历史自划转）删除前拒绝，防止余额回流；
        // 其它停用钱包保持原基线行为。
        validateBillWalletsNotArchived(bill);
    }

    /**
     * 账单两端均不得引用本方案已归档的旧微信钱包。
     */
    private void validateBillWalletsNotArchived(Bill bill) {
        validateWalletIdNotArchived(bill.getLedgerId(), bill.getWalletId());
        Long from = bill.getFromWalletId();
        if (from != null && from != 0L) {
            validateWalletIdNotArchived(bill.getLedgerId(), from);
        }
    }

    private void validateWalletIdNotArchived(Long ledgerId, Long walletId) {
        if (walletId == null || walletId == 0L) {
            return;
        }
        Wallet wallet = walletMapper.selectById(walletId);
        if (wallet != null) {
            validateNotArchivedWallet(ledgerId, wallet);
        }
    }

    /**
     * 仅拒绝本方案已归档（已迁移为停用）的旧微信钱包；其它停用钱包保持原基线。
     */
    private void validateNotArchivedWallet(Long ledgerId, Wallet wallet) {
        if (WechatWalletMergeMapping.isArchivedSource(ledgerId, wallet.getId(), wallet.getStatus())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_ARCHIVED);
        }
    }

    /**
     * 批量删除前置校验：在共用 {@link #validateDeletable} 基础上，
     * 按批准方案对特殊类型（3-6）做整批保守拒绝（单删仍允许，批删更严格）。
     */
    private void validateBatchDeletable(Bill bill) {
        if (bill.getType() != null && isSpecialType(bill.getType())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.BILL_BATCH_DELETE_INVALID);
        }
        validateDeletable(bill);
    }

    /**
     * 执行删除副作用（单删/批删共用）：余额回滚 → 逻辑删除 → 附件级联（提交后物理删文件）。
     * <p>必须由调用方保证：账单已 FOR UPDATE 锁定、账本归属已校验、删除前置校验已全部通过。
     * <p>附件删除通过 {@link BillAttachmentServiceImpl#deleteByBillId} 的事务提交后回调物理删文件，
     * 任何 DB 回滚都不会导致物理附件先行消失；批量路径已先完成全部预校验再进入本方法。
     */
    private void applyDeleteSideEffects(Bill bill) {
        Long id = bill.getId();
        // 回滚账单对钱包余额的影响：特殊类型回滚两行，收支/退款回滚单行
        if (isSpecialType(bill.getType())) {
            applyTwoWalletDelta(bill.getWalletId(), bill.getFromWalletId(), bill.getAmount(), bill.getType(), true);
        } else {
            // 删除退款账单（type=7）必须扣回退款已加回的金额；收支按原方向反向回滚
            updateWalletBalance(bill.getWalletId(), reverseType(bill.getType()), bill.getAmount());
        }
        // 删除账单
        billMapper.deleteById(id);
        // 级联删除账单附件（物理删文件 + 逻辑删记录；物理删在事务提交后）
        billAttachmentService.deleteByBillId(id);
    }

    /**
     * 保存账单标签：入参空直接返回；distinct 去重；单账单最多 5 个；逐步校验标签存在且归属同一账本；循环插入 bill_tag
     */
    private void saveBillTags(Long billId, Long ledgerId, List<Long> tagIds) {
        if (billId == null || tagIds == null || tagIds.isEmpty()) {
            return;
        }
        // distinct 去重
        Set<Long> distinct = new HashSet<>(tagIds);
        // 单账单标签数量不能超过 5 个
        if (distinct.size() > TAG_LIMIT) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_COUNT_EXCEED);
        }
        // 逐个校验标签存在且属于同一账本，然后插入关联
        for (Long tagId : distinct) {
            Tag tag = tagMapper.selectById(tagId);
            if (tag == null) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_NOT_EXISTS);
            }
            if (!Objects.equals(tag.getLedgerId(), ledgerId)) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.TAG_LEDGER_MISMATCH);
            }
            // 优先复用/恢复已逻辑删除的历史关联行（避免多次逻辑删后 uk_bill_tag 冲突），无则新插入
            BillTag deleted = billTagMapper.selectDeletedByBillTag(billId, tagId);
            if (deleted != null) {
                billTagMapper.restoreById(deleted.getId());
                continue;
            }
            BillTag billTag = new BillTag();
            billTag.setBillId(billId);
            billTag.setTagId(tagId);
            billTag.setLedgerId(ledgerId);
            billTagMapper.insert(billTag);
        }
    }

    /**
     * 校验账本、钱包、分类存在，且钱包/分类属于同一账本，分类类型与账单类型一致
     */
    private void validateAssociated(Long ledgerId, Long walletId, Long categoryId, Integer type) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验钱包存在且属于同一账本
        Wallet wallet = walletMapper.selectById(walletId);
        if (wallet == null || !Objects.equals(wallet.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_LEDGER_MISMATCH);
        }
        // 仅本方案已归档的旧微信钱包拒绝新增/修改；其它停用钱包保持原基线行为
        validateNotArchivedWallet(ledgerId, wallet);
        // 校验分类存在且属于同一账本（预置分类 ledgerId=0 全局可用）
        Category category = categoryMapper.selectById(categoryId);
        if (category == null || !Objects.equals(category.getLedgerId(), 0L) && !Objects.equals(category.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_LEDGER_MISMATCH);
        }
        // 校验分类类型与账单类型一致
        if (!Objects.equals(category.getType(), type)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_CATEGORY_TYPE_MISMATCH);
        }
    }

    /**
     * 更新账单时联动更新钱包余额：先按旧值 -1 倍 delta 回滚，再按新值 delta 应用。
     * 若新旧钱包相同，则合并为一次净更新，避免两次原子操作。
     */
    private void updateBillWalletBalance(Bill oldBill, BillBO billBO) {
        if (Objects.equals(oldBill.getWalletId(), billBO.getWalletId())) {
            // 同一钱包：净 delta = 新值 delta - 旧值 delta，一次原子更新即可
            BigDecimal oldDelta = oldBill.getType() == TYPE_EXPENSE
                    ? oldBill.getAmount().negate() : oldBill.getAmount();
            BigDecimal newDelta = billBO.getType() == TYPE_EXPENSE
                    ? billBO.getAmount().negate() : billBO.getAmount();
            updateWalletBalanceByDelta(billBO.getWalletId(), newDelta.subtract(oldDelta));
        } else {
            // 不同钱包：旧钱包按旧值回滚，新钱包按新值应用，需两次原子更新
            updateWalletBalance(oldBill.getWalletId(), reverseType(oldBill.getType()), oldBill.getAmount());
            updateWalletBalance(billBO.getWalletId(), billBO.getType(), billBO.getAmount());
        }
    }

    /**
     * 联动更新钱包余额：支出减、收入加，使用数据库原子更新
     */
    private void updateWalletBalance(Long walletId, Integer type, BigDecimal amount) {
        // 支出金额取负、收入金额取正，作为余额增量
        BigDecimal delta = type == TYPE_EXPENSE ? amount.negate() : amount;
        updateWalletBalanceByDelta(walletId, delta);
    }

    /**
     * 按 delta 原子更新钱包余额（delta 为正表示加，为负表示减）
     */
    private void updateWalletBalanceByDelta(Long walletId, BigDecimal delta) {
        // 使用 SQL 原子更新，避免并发下余额计算错误；影响行数为 0 表示钱包不存在
        int rows = walletMapper.addBalance(walletId, delta);
        if (rows == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_NOT_EXISTS);
        }
    }

    /**
     * 将类型反转，用于回滚钱包余额：
     * <ul>
     *   <li>支出(1) → 收入方向（加回）；收入(2) → 支出方向（扣减）</li>
     *   <li>退款(7) 非支出，落回支出方向（删除退款账单扣回已加回的金额）</li>
     * </ul>
     * 特殊类型（转账/借出/借入/还款）显式防空转，不能按收入处理。
     */
    private int reverseType(Integer type) {
        if (isSpecialType(type)) {
            // 特殊类型（转账/借出/借入/还款）不应走此处回滚，防御性抛错避免被当作收入处理
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_CATEGORY_TYPE_MISMATCH);
        }
        return type == TYPE_EXPENSE ? TYPE_INCOME : TYPE_EXPENSE;
    }

    /**
     * 是否特殊类型（转账/借出/借入/还款，双钱包联动余额的一族）
     */
    private boolean isSpecialType(Integer type) {
        return type != null
                && (type == TYPE_TRANSFER || type == TYPE_LEND || type == TYPE_BORROW || type == TYPE_REPAY);
    }

    /**
     * 校验转账：转出/转入钱包必填、不相等、都存在且属于同一账本
     */
    private void validateTransfer(Long ledgerId, Long walletId, Long fromWalletId) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        if (fromWalletId == null || fromWalletId == 0L) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_LEDGER_MISMATCH);
        }
        if (Objects.equals(walletId, fromWalletId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TRANSFER_WALLET_SAME);
        }
        // 两钱包都必须存在且属于同一账本
        Wallet outWallet = walletMapper.selectById(walletId);
        Wallet inWallet = walletMapper.selectById(fromWalletId);
        if (outWallet == null || inWallet == null
                || !Objects.equals(outWallet.getLedgerId(), ledgerId)
                || !Objects.equals(inWallet.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TRANSFER_WALLET_NOT_MATCH);
        }
        // 仅本方案已归档的旧微信钱包不参与新的转账写入；其它停用钱包保持原基线
        validateNotArchivedWallet(ledgerId, outWallet);
        validateNotArchivedWallet(ledgerId, inWallet);
    }

    /**
     * 校验债务账单（借出/借入/还款）：账本归属、关联钱包存在且同账本、两钱包不相等，
     * 并校验关联钱包类型与类型匹配（借出=应收款62，借入/还款=应付款61）
     */
    private void validateDebtBill(Long ledgerId, Long walletId, Long fromWalletId, Integer type) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        if (fromWalletId == null || fromWalletId == 0L) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_LEDGER_MISMATCH);
        }
        if (Objects.equals(walletId, fromWalletId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TRANSFER_WALLET_SAME);
        }
        // 两钱包都必须存在且属于同一账本
        Wallet wallet = walletMapper.selectById(walletId);
        Wallet debtWallet = walletMapper.selectById(fromWalletId);
        if (wallet == null || debtWallet == null
                || !Objects.equals(wallet.getLedgerId(), ledgerId)
                || !Objects.equals(debtWallet.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.TRANSFER_WALLET_NOT_MATCH);
        }
        // 校验关联债务钱包类型：借出接应收款62，借入/还款接应付款61
        int expectedDebtWalletType = type == TYPE_LEND ? WALLET_TYPE_DEBT_RECEIVABLE : WALLET_TYPE_DEBT_PAYABLE;
        if (!Objects.equals(debtWallet.getType(), expectedDebtWalletType)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.DEBT_WALLET_TYPE_MISMATCH);
        }
        // 仅本方案已归档的旧微信钱包不参与新的借还写入；其它停用钱包保持原基线
        validateNotArchivedWallet(ledgerId, wallet);
        validateNotArchivedWallet(ledgerId, debtWallet);
    }

    /**
     * 特殊类型（转账/借出/借入/还款）联动两钱包余额。
     * <p>各类型正向着法（rollback=true 时全部取反）：
     * <ul>
     *   <li>3 转账：主钱包 -a，关联钱包 +a（转入）</li>
     *   <li>4 借出：主钱包 -a，关联钱包 +a（应收款）</li>
     *   <li>5 借入：主钱包 +a，关联钱包 +a（应付款）</li>
     *   <li>6 还款：主钱包 -a，关联钱包 -a（应付款）</li>
     * </ul>
     * 严格按钱包 id 升序执行两行原子更新，避免并发下不同批次交叉加锁导致死锁。
     *
     * @param walletId     主钱包
     * @param fromWalletId 关联钱包
     * @param amount       金额
     * @param type         账单类型
     * @param rollback     true=回滚（反转正负），false=正向应用
     */
    private void applyTwoWalletDelta(Long walletId, Long fromWalletId, BigDecimal amount, Integer type, boolean rollback) {
        // 正向主钱包 delta 与关联钱包 delta，滚回时全部取反
        BigDecimal walletDelta;
        BigDecimal fromDelta;
        switch (type) {
            case TYPE_TRANSFER:
            case TYPE_LEND:
                // 转账/借出：主钱包 -a，关联钱包 +a
                walletDelta = amount.negate();
                fromDelta = amount;
                break;
            case TYPE_BORROW:
                // 借入：主钱包 +a，关联钱包 +a
                walletDelta = amount;
                fromDelta = amount;
                break;
            case TYPE_REPAY:
                // 还款：主钱包 -a，关联钱包 -a
                walletDelta = amount.negate();
                fromDelta = amount.negate();
                break;
            default:
                // 其它类型不应走到此，防御性抛错
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_CATEGORY_TYPE_MISMATCH);
        }
        if (rollback) {
            walletDelta = walletDelta.negate();
            fromDelta = fromDelta.negate();
        }
        // 按钱包 id 升序固定加锁顺序，避免并发交叉加锁死锁
        if (walletId < fromWalletId) {
            updateWalletBalanceByDelta(walletId, walletDelta);
            updateWalletBalanceByDelta(fromWalletId, fromDelta);
        } else {
            updateWalletBalanceByDelta(fromWalletId, fromDelta);
            updateWalletBalanceByDelta(walletId, walletDelta);
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Set<Long> listRefundedSourceIds(List<Long> sourceIds) {
        if (sourceIds == null || sourceIds.isEmpty()) {
            return new HashSet<>();
        }
        // 查 bill 表中 type=7 且 remark 匹配"退款-原账单[id]"，把已退的原账单 id 收集为集合
        List<Bill> refunds = billMapper.selectList(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getType, TYPE_REFUND)
                .likeRight(Bill::getRemark, "退款-原账单[")
                .eq(Bill::getDeleted, false));
        Set<Long> result = new HashSet<>();
        for (Bill r : refunds) {
            String remark = r.getRemark();
            if (remark == null) continue;
            int l = remark.indexOf('[');
            int rIdx = remark.indexOf(']', l + 1);
            if (l < 0 || rIdx <= l) continue;
            try {
                Long sid = Long.parseLong(remark.substring(l + 1, rIdx));
                if (sourceIds.contains(sid)) {
                    result.add(sid);
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }

}
