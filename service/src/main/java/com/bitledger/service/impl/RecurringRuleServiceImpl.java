package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.RecurringRuleMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Category;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.RecurringRule;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.pojo.bo.RecurringRuleBO;
import com.bitledger.pojo.vo.RecurringRuleVO;
import com.bitledger.service.BillService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.service.WechatWalletMergeMapping;
import com.bitledger.service.LoginUserContext.LoginUser;
import com.bitledger.service.RecurringRuleService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 周期记账规则 Service 实现
 */
@Service
@Slf4j
public class RecurringRuleServiceImpl implements RecurringRuleService {

    /**
     * 周期类型：每月
     */
    private static final int PERIOD_TYPE_MONTHLY = 1;

    /**
     * 周期类型：每周
     */
    private static final int PERIOD_TYPE_WEEKLY = 2;

    /**
     * 期次格式：月度 yyyy-MM
     */
    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM");

    /**
     * 期次格式：周 YYYY-Www（ISO 周基准年）
     */
    private static final DateTimeFormatter WEEK_FORMATTER = DateTimeFormatter.ofPattern("YYYY-'W'ww");

    @Resource
    private RecurringRuleMapper recurringRuleMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private CategoryMapper categoryMapper;

    @Resource
    private LedgerMapper ledgerMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private BillService billService;

    @Resource
    private LedgerService ledgerService;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createRecurringRule(RecurringRuleBO recurringRuleBO) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(recurringRuleBO.getLedgerId());
        // 校验触发日设置与钱包/分类归属
        validateDaySettings(recurringRuleBO.getPeriodType(), recurringRuleBO.getDayOfMonth(), recurringRuleBO.getDayOfWeek());
        validateWalletCategoryMatch(recurringRuleBO.getLedgerId(), recurringRuleBO.getWalletId(),
                recurringRuleBO.getCategoryId(), recurringRuleBO.getType());
        // 插入
        RecurringRule entity = BeanUtil.toBean(recurringRuleBO, RecurringRule.class);
        recurringRuleMapper.insert(entity);
        return entity.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateRecurringRule(RecurringRuleBO recurringRuleBO) {
        // 校验规则存在并取出原 ledgerId
        RecurringRule entity = validateExists(recurringRuleBO.getId());
        // 校验账本归属（取规则原 ledgerId）
        ledgerService.validateLedgerOwner(entity.getLedgerId());
        // 校验触发日设置与钱包/分类归属（以原账本为上下文）
        validateDaySettings(recurringRuleBO.getPeriodType(), recurringRuleBO.getDayOfMonth(), recurringRuleBO.getDayOfWeek());
        validateWalletCategoryMatch(entity.getLedgerId(), recurringRuleBO.getWalletId(),
                recurringRuleBO.getCategoryId(), recurringRuleBO.getType());
        // 更新（保留原 ledgerId）
        RecurringRule update = new RecurringRule();
        update.setId(recurringRuleBO.getId());
        update.setLedgerId(entity.getLedgerId());
        update.setWalletId(recurringRuleBO.getWalletId());
        update.setCategoryId(recurringRuleBO.getCategoryId());
        update.setType(recurringRuleBO.getType());
        update.setAmount(recurringRuleBO.getAmount());
        update.setPeriodType(recurringRuleBO.getPeriodType());
        update.setDayOfMonth(recurringRuleBO.getPeriodType() == PERIOD_TYPE_MONTHLY ? recurringRuleBO.getDayOfMonth() : null);
        update.setDayOfWeek(recurringRuleBO.getPeriodType() == PERIOD_TYPE_WEEKLY ? recurringRuleBO.getDayOfWeek() : null);
        update.setRemark(recurringRuleBO.getRemark());
        recurringRuleMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteRecurringRule(Long id) {
        // 校验规则存在并校验归属
        RecurringRule entity = validateExists(id);
        ledgerService.validateLedgerOwner(entity.getLedgerId());
        // 删除
        recurringRuleMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public RecurringRuleVO getRecurringRule(Long id) {
        RecurringRule entity = validateExists(id);
        ledgerService.validateLedgerOwner(entity.getLedgerId());
        return toVO(entity);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<RecurringRuleVO> getRecurringRuleList(Long ledgerId) {
        // 校验账本归属
        ledgerService.validateLedgerOwner(ledgerId);
        List<RecurringRule> list = recurringRuleMapper.selectList(
                new LambdaQueryWrapperX<RecurringRule>()
                        .eq(RecurringRule::getLedgerId, ledgerId)
                        .orderByDesc(RecurringRule::getId));
        List<RecurringRuleVO> result = new ArrayList<>();
        for (RecurringRule r : list) {
            result.add(toVO(r));
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long generateBill(Long ruleId, LocalDate dueDate) {
        RecurringRule rule = validateExists(ruleId);
        // 生成期次标识（月度/周），已存在则幂等返回 null
        String period = buildPeriod(rule, dueDate);
        if (billMapper.selectCountByRecurring(ruleId, period) > 0) {
            return null;
        }
        // 定时任务无登录态：按 rule.ledgerId 查账本 userId 注入登录上下文，供 createRecurringBill 的账本归属校验使用
        // HTTP trigger 入口已在 Controller 侧先校验当前用户拥有该规则，二者不会切换用户上下文
        Ledger ledger = ledgerMapper.selectById(rule.getLedgerId());
        if (ledger == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS);
        }
        // 保存调用前的登录上下文，finally 中恢复（而非无条件 clear），避免破坏外层 HTTP 请求的登录态
        LoginUserContext.LoginUser prev = LoginUserContext.get();
        LoginUserContext.set(new LoginUser(ledger.getUserId(), ""));
        try {
            // 组装周期账单入参，billTime 用触发日 00:00:00
            BillBO billBO = new BillBO();
            billBO.setLedgerId(rule.getLedgerId());
            billBO.setWalletId(rule.getWalletId());
            billBO.setCategoryId(rule.getCategoryId());
            billBO.setType(rule.getType());
            billBO.setAmount(rule.getAmount());
            billBO.setBillTime(dueDate.atStartOfDay());
            billBO.setRemark(rule.getRemark());
            billBO.setRecurringRuleId(ruleId);
            billBO.setRecurringPeriod(period);
            try {
                // 走最小受控内部路径：sourceType=4 + 周期字段由规则驱动覆盖
                return billService.createRecurringBill(billBO);
            } catch (DuplicateKeyException e) {
                // 并发/重跑唯一键冲突：该期次已存在，忽略并返回 null
                log.warn("[generateBill] ruleId={} period={} 唯一键冲突，跳过", ruleId, period);
                return null;
            }
        } finally {
            // 恢复调用前上下文；调用前无上下文（定时任务）才 clear
            if (prev != null) {
                LoginUserContext.set(prev);
            } else {
                LoginUserContext.clear();
            }
        }
    }

    @Override
    public void scanAndGenerate(LocalDate date) {
        // 扫全部未删除规则，内存判定今日是否命中触发条件；单条失败记 warn 不中断
        List<RecurringRule> list = recurringRuleMapper.selectList();
        for (RecurringRule rule : list) {
            try {
                if (isDue(rule, date)) {
                    generateBill(rule.getId(), date);
                    // 更新最近生成时间
                    RecurringRule update = new RecurringRule();
                    update.setId(rule.getId());
                    update.setLastGenerateTime(date.atStartOfDay());
                    recurringRuleMapper.updateById(update);
                }
            } catch (Exception e) {
                log.warn("[scanAndGenerate] ruleId={} 今日生成失败", rule.getId(), e);
            }
        }
    }

    /**
     * 校验周期规则存在并返回
     */
    private RecurringRule validateExists(Long id) {
        RecurringRule entity = recurringRuleMapper.selectById(id);
        if (entity == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_NOT_EXISTS);
        }
        return entity;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public void validateRuleOwner(Long id) {
        // 校验规则存在且归属当前登录用户（不存在抛规则不存在，非本人抛 403）
        RecurringRule entity = validateExists(id);
        ledgerService.validateLedgerOwner(entity.getLedgerId());
    }

    /**
     * 校验触发日设置与周期类型配套
     */
    private void validateDaySettings(Integer periodType, Integer dayOfMonth, Integer dayOfWeek) {
        if (periodType != null && periodType == PERIOD_TYPE_MONTHLY) {
            if (dayOfMonth == null || dayOfMonth < 1 || dayOfMonth > 31) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_DAY_INVALID);
            }
        } else if (periodType != null && periodType == PERIOD_TYPE_WEEKLY) {
            if (dayOfWeek == null || dayOfWeek < 1 || dayOfWeek > 7) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_DAY_INVALID);
            }
        } else {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_DAY_INVALID);
        }
    }

    /**
     * 校验钱包/分类存在且属于同一账本，分类类型与规则类型一致（预置分类 ledgerId=0 全局可用）
     */
    private void validateWalletCategoryMatch(Long ledgerId, Long walletId, Long categoryId, Integer type) {
        Wallet wallet = walletMapper.selectById(walletId);
        if (wallet == null || !Objects.equals(wallet.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_WALLET_CATEGORY_MISMATCH);
        }
        // 仅本方案已归档的旧微信钱包拒绝新周期规则；其它停用钱包保持原基线
        if (WechatWalletMergeMapping.isArchivedSource(ledgerId, wallet.getId(), wallet.getStatus())) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.WALLET_ARCHIVED);
        }
        Category category = categoryMapper.selectById(categoryId);
        if (category == null
                || category.getLedgerId() != null && category.getLedgerId() != 0 && !Objects.equals(category.getLedgerId(), ledgerId)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_WALLET_CATEGORY_MISMATCH);
        }
        if (!Objects.equals(category.getType(), type)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECURRING_RULE_WALLET_CATEGORY_MISMATCH);
        }
    }

    /**
     * 校验指定日期是否命中规则的触发条件：每月=日相同，每周=星期相同
     */
    private boolean isDue(RecurringRule rule, LocalDate date) {
        if (rule.getPeriodType() != null && rule.getPeriodType() == PERIOD_TYPE_MONTHLY) {
            return rule.getDayOfMonth() != null && date.getDayOfMonth() == rule.getDayOfMonth();
        }
        if (rule.getPeriodType() != null && rule.getPeriodType() == PERIOD_TYPE_WEEKLY) {
            return rule.getDayOfWeek() != null && date.getDayOfWeek().getValue() == rule.getDayOfWeek();
        }
        return false;
    }

    /**
     * 生成期次标识：月度 yyyy-MM，周 YYYY-Www
     */
    private String buildPeriod(RecurringRule rule, LocalDate date) {
        if (rule.getPeriodType() != null && rule.getPeriodType() == PERIOD_TYPE_WEEKLY) {
            return WEEK_FORMATTER.format(date);
        }
        return MONTH_FORMATTER.format(date);
    }

    /**
     * 实体转 VO，填充钱包名/分类名
     */
    private RecurringRuleVO toVO(RecurringRule entity) {
        RecurringRuleVO vo = new RecurringRuleVO();
        vo.setId(entity.getId());
        vo.setLedgerId(entity.getLedgerId());
        vo.setWalletId(entity.getWalletId());
        vo.setCategoryId(entity.getCategoryId());
        vo.setType(entity.getType());
        vo.setAmount(entity.getAmount());
        vo.setPeriodType(entity.getPeriodType());
        vo.setDayOfMonth(entity.getDayOfMonth());
        vo.setDayOfWeek(entity.getDayOfWeek());
        vo.setRemark(entity.getRemark());
        vo.setLastGenerateTime(entity.getLastGenerateTime());
        vo.setCreateTime(entity.getCreateTime());
        // 填充分类名/钱包名（可能已删则置空）
        Category category = categoryMapper.selectById(entity.getCategoryId());
        if (category != null) {
            vo.setCategoryName(category.getName());
        }
        Wallet wallet = walletMapper.selectById(entity.getWalletId());
        if (wallet != null) {
            vo.setWalletName(wallet.getName());
        }
        return vo;
    }

}