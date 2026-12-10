package com.bitledger.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.Wallet;
import com.bitledger.pojo.bo.LedgerBO;
import com.bitledger.pojo.bo.LedgerPageBO;
import com.bitledger.pojo.bo.LedgerReorderBO;
import com.bitledger.service.LedgerService;
import com.bitledger.service.LoginUserContext;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.PageResult;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 账本 Service 实现
 */
@Service
public class LedgerServiceImpl implements LedgerService {

    /**
     * 账本范围：当前用户全部启用账本
     */
    private static final String SCOPE_ALL = "ALL";

    /**
     * 账本范围：固定自选账本
     */
    private static final String SCOPE_SELECTED = "SELECTED";

    /**
     * 启用状态
     */
    private static final int STATUS_ENABLED = 0;

    @Resource
    private LedgerMapper ledgerMapper;

    @Resource
    private WalletMapper walletMapper;

    @Resource
    private BillMapper billMapper;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public Long createLedger(LedgerBO ledgerBO) {
        // 设置所属用户（当前登录用户），并校验账本名称唯一（同用户内，新增不排除任何记录）
        Long userId = LoginUserContext.getUserId();
        validateNameUnique(userId, ledgerBO.getName(), null);
        // 拷贝入参并插入数据库，插入后自动回填生成的主键
        Ledger ledger = BeanUtil.toBean(ledgerBO, Ledger.class);
        ledger.setUserId(userId);
        ledgerMapper.insert(ledger);
        return ledger.getId();
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void updateLedger(LedgerBO ledgerBO) {
        // 锁定旧账本：单项编辑与整组重排并发时，避免先读后写覆盖对方已提交的顺序
        Ledger old = validateLedgerOwnerForUpdate(ledgerBO.getId());
        // 校验账本名称唯一（同用户内，排除自身）
        validateNameUnique(LoginUserContext.getUserId(), ledgerBO.getName(), old.getId());
        // 更新
        Ledger update = BeanUtil.toBean(ledgerBO, Ledger.class);
        if (ledgerBO.getSort() == null) {
            // 普通编辑不传 sort：保持库内排序不变
            update.setSort(null);
        } else if (Objects.equals(ledgerBO.getSort(), old.getSort())) {
            // 旧整对象携带库内当前 sort：兼容，不重复写排序
            update.setSort(null);
        } else if (ledgerBO.getExpectedSort() == null
                || !Objects.equals(ledgerBO.getExpectedSort(), old.getSort())) {
            // 显式修改 sort 但缺少/错误 expectedSort：页面顺序已过时或并发修改，提示刷新，不盖回
            throwOrderConflict();
        }
        ledgerMapper.updateById(update);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void reorderLedgers(LedgerReorderBO reorderBO) {
        Long userId = LoginUserContext.getUserId();
        // 锁定当前用户全部未删除账本（含停用），用 idx_user_id 的 next-key lock 阻止并发新增/停用/删除/修改穿插
        List<Ledger> lockedLedgers = ledgerMapper.selectByUserIdForUpdate(userId);
        Map<Long, Ledger> activeLedgers = new LinkedHashMap<>();
        for (Ledger ledger : lockedLedgers) {
            if (Integer.valueOf(0).equals(ledger.getStatus())) {
                activeLedgers.put(ledger.getId(), ledger);
            }
        }
        // 快照与目标顺序必须是同一组启用账本；缺失/重复/跨用户/停用/已删除都视为快照过时
        Map<Long, Integer> expectedSorts = validateReorderSnapshot(reorderBO);
        Set<Long> orderIds = new HashSet<>();
        for (Long id : reorderBO.getOrder()) {
            if (id == null || !orderIds.add(id)) {
                throwOrderConflict();
            }
        }
        if (!expectedSorts.keySet().equals(orderIds)
                || !expectedSorts.keySet().equals(activeLedgers.keySet())) {
            throwOrderConflict();
        }
        // 快照中的旧排序值必须与库内一致，防止旧页面/并发修改被静默覆盖
        for (Ledger ledger : activeLedgers.values()) {
            if (!Objects.equals(expectedSorts.get(ledger.getId()), ledger.getSort())) {
                throwOrderConflict();
            }
        }
        // 按目标顺序写 1..N，仅更新排序值变化的行；条件更新带 owner/启用/旧值限定，失败整批回滚
        int targetSort = 1;
        for (Long id : reorderBO.getOrder()) {
            Ledger ledger = activeLedgers.get(id);
            if (!Objects.equals(ledger.getSort(), targetSort)) {
                int updated = ledgerMapper.updateSortIfExpected(id, userId, targetSort, ledger.getSort());
                if (updated != 1) {
                    throwOrderConflict();
                }
            }
            targetSort++;
        }
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteLedger(Long id) {
        // 校验存在且归属当前用户
        validateLedgerOwner(id);
        // 校验该账本下无钱包和账单数据（防止级联删除后出现孤儿数据）
        Long walletCount = walletMapper.selectCount(new LambdaQueryWrapperX<Wallet>()
                .eq(Wallet::getLedgerId, id));
        Long billCount = billMapper.selectCount(new LambdaQueryWrapperX<Bill>()
                .eq(Bill::getLedgerId, id));
        if ((walletCount != null && walletCount > 0) || (billCount != null && billCount > 0)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_HAS_DATA);
        }
        // 删除
        ledgerMapper.deleteById(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Ledger getLedger(Long id) {
        return validateLedgerOwner(id);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public PageResult<Ledger> getLedgerPage(LedgerPageBO pageBO) {
        return ledgerMapper.selectPage(pageBO, new LambdaQueryWrapperX<Ledger>()
                .likeIfPresent(Ledger::getName, pageBO.getName())
                .eqIfPresent(Ledger::getStatus, pageBO.getStatus())
                .orderByDesc(Ledger::getId)
                .eq(Ledger::getUserId, LoginUserContext.getUserId()));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Ledger> getLedgerList() {
        return ledgerMapper.selectList(new LambdaQueryWrapperX<Ledger>()
                .orderByDesc(Ledger::getId)
                .eq(Ledger::getUserId, LoginUserContext.getUserId()));
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public Ledger validateLedgerOwner(Long id) {
        // 账本不存在时抛出异常
        Ledger ledger = ledgerMapper.selectById(id);
        if (ledger == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS);
        }
        // 账本不属于当前用户时抛出异常
        if (!Objects.equals(ledger.getUserId(), LoginUserContext.getUserId())) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
        return ledger;
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<Ledger> resolveReadableLedgerScope(String scope, List<String> ledgerIds) {
        // 可信身份只从登录上下文获取，不接受客户端传入 userId
        Long userId = LoginUserContext.getUserId();
        if (userId == null) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.UNAUTHORIZED);
        }
        if (SCOPE_ALL.equals(scope)) {
            // ALL 每次重新解析本人当前启用集；携带自选列表视为口径不明确，整组拒绝
            if (ledgerIds != null && !ledgerIds.isEmpty()) {
                throwScopeInvalid();
            }
            return ledgerMapper.selectList(new LambdaQueryWrapperX<Ledger>()
                    .eq(Ledger::getUserId, userId)
                    .eq(Ledger::getStatus, STATUS_ENABLED)
                    .orderByAsc(Ledger::getSort)
                    .orderByAsc(Ledger::getId));
        }
        if (!SCOPE_SELECTED.equals(scope)) {
            throwScopeInvalid();
        }
        // 自选必须非空、可精确解析为长整型且无重复
        List<Long> selectedIds = parseSelectedLedgerIds(ledgerIds);
        List<Ledger> selected = ledgerMapper.selectByIds(selectedIds);
        if (selected == null || selected.size() != selectedIds.size()) {
            // 不存在/已删除/非本人均在数量不一致时统一按范围无效处理，不暴露归属
            throwScopeInvalid();
        }
        Map<Long, Ledger> selectedById = new HashMap<>();
        for (Ledger ledger : selected) {
            if (!Objects.equals(ledger.getUserId(), userId)
                    || !Integer.valueOf(STATUS_ENABLED).equals(ledger.getStatus())) {
                throwScopeInvalid();
            }
            selectedById.put(ledger.getId(), ledger);
        }
        // 保持请求顺序并再次确认每个编号都已解析，任一缺失整组拒绝
        List<Ledger> result = new ArrayList<>(selectedIds.size());
        for (Long id : selectedIds) {
            Ledger ledger = selectedById.get(id);
            if (ledger == null) {
                throwScopeInvalid();
            }
            result.add(ledger);
        }
        return result;
    }

    /**
     * 严格解析自选账本编号：空列表、空项、非法数字、非正数或重复均整组拒绝
     *
     * @param ledgerIds 自选账本编号（wire 字符串）
     * @return 去重前的请求顺序编号列表
     */
    private List<Long> parseSelectedLedgerIds(List<String> ledgerIds) {
        if (ledgerIds == null || ledgerIds.isEmpty()) {
            throwScopeInvalid();
        }
        Set<Long> seen = new HashSet<>();
        List<Long> ids = new ArrayList<>(ledgerIds.size());
        for (String raw : ledgerIds) {
            if (raw == null || raw.trim().isEmpty()) {
                throwScopeInvalid();
            }
            long id;
            try {
                id = Long.parseLong(raw.trim());
            } catch (NumberFormatException e) {
                throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_SCOPE_INVALID);
            }
            if (id <= 0 || !seen.add(id)) {
                throwScopeInvalid();
            }
            ids.add(id);
        }
        return ids;
    }

    /**
     * 抛出统一的账本范围无效业务码，供客户端刷新账本选择；不区分停用/不存在/非本人
     */
    private void throwScopeInvalid() {
        throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_SCOPE_INVALID);
    }

    /**
     * 锁定并校验账本归属：账本存在且属于当前登录用户（供 update 先读后写使用）
     *
     * @param id 账本编号
     * @return 加锁读取的账本实体
     */
    private Ledger validateLedgerOwnerForUpdate(Long id) {
        Ledger ledger = ledgerMapper.selectByIdForUpdate(id);
        if (ledger == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NOT_EXISTS);
        }
        if (!Objects.equals(ledger.getUserId(), LoginUserContext.getUserId())) {
            throw ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN);
        }
        return ledger;
    }

    /**
     * 校验排序快照结构并转换为 id -> 旧排序值；重复编号、空项或缺少列表都按冲突处理
     *
     * @param reorderBO 排序入参
     * @return 快照中的 id -> 旧排序值
     */
    private Map<Long, Integer> validateReorderSnapshot(LedgerReorderBO reorderBO) {
        if (reorderBO == null || reorderBO.getExpected() == null || reorderBO.getOrder() == null) {
            throwOrderConflict();
        }
        Map<Long, Integer> expectedSorts = new LinkedHashMap<>();
        for (LedgerReorderBO.ExpectedSort expected : reorderBO.getExpected()) {
            if (expected == null || expected.getId() == null || expected.getSort() == null
                    || expectedSorts.put(expected.getId(), expected.getSort()) != null) {
                throwOrderConflict();
            }
        }
        return expectedSorts;
    }

    /**
     * 抛出稳定的排序冲突业务码，供客户端提示刷新（不得自动用新快照盖回）
     */
    private void throwOrderConflict() {
        throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_ORDER_CONFLICT);
    }

    /**
     * 校验账本名称唯一（同用户内）：不同用户可同名，同用户重复拒绝
     *
     * @param userId    用户编号
     * @param name      账本名称
     * @param excludeId 需排除的账本编号（修改时传自身 id；新增传 null，不加排他条件）
     */
    private void validateNameUnique(Long userId, String name, Long excludeId) {
        // 名称为空时无需校验
        if (StrUtil.isBlank(name)) {
            return;
        }
        // 按用户 + 名称查询，若已存在同名账本则不允许创建/修改
        Ledger ledger = ledgerMapper.selectOne(new LambdaQueryWrapperX<Ledger>()
                .eq(Ledger::getUserId, userId)
                .eq(Ledger::getName, name)
                .ne(excludeId != null, Ledger::getId, excludeId));
        if (ledger != null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.LEDGER_NAME_EXISTS);
        }
    }

}
