package com.bitledger.service;

import com.bitledger.pojo.Ledger;
import com.bitledger.pojo.bo.LedgerBO;
import com.bitledger.pojo.bo.LedgerPageBO;
import com.bitledger.pojo.bo.LedgerReorderBO;
import com.bitledger.utils.PageResult;

import java.util.List;

/**
 * 账本 Service
 */
public interface LedgerService {

    /**
     * 创建账本
     *
     * @param ledgerBO 账本创建入参
     * @return 新建账本的编号
     */
    Long createLedger(LedgerBO ledgerBO);

    /**
     * 更新账本
     *
     * @param ledgerBO 账本更新入参（id 必填；显式修改 sort 时 expectedSort 必填且须等于库内旧值）
     */
    void updateLedger(LedgerBO ledgerBO);

    /**
     * 整组重排当前用户的启用账本顺序。
     * <p>客户端需提交当前看到的启用账本快照（id + sort）与目标 id 顺序；服务端在事务内锁定
     * 当前用户账本范围，校验快照与目标为同一组启用账本且旧排序值未被并发修改，仅更新发生变化的行。
     * 任一冲突整批回滚，不自动覆盖客户端快照。
     *
     * @param reorderBO 排序快照与目标顺序
     */
    void reorderLedgers(LedgerReorderBO reorderBO);

    /**
     * 删除账本
     *
     * @param id 账本编号
     */
    void deleteLedger(Long id);

    /**
     * 获得账本
     *
     * @param id 账本编号
     * @return 账本实体，不存在时返回 null
     */
    Ledger getLedger(Long id);

    /**
     * 获得账本分页
     *
     * @param pageBO 账本分页查询入参
     * @return 账本分页结果
     */
    PageResult<Ledger> getLedgerPage(LedgerPageBO pageBO);

    /**
     * 获得账本列表
     *
     * @return 全部账本列表
     */
    List<Ledger> getLedgerList();

    /**
     * 校验账本归属：账本存在且属于当前登录用户
     *
     * @param id 账本编号
     * @return 账本实体（校验通过时非空）
     */
    Ledger validateLedgerOwner(Long id);

    /**
     * 从可信登录身份解析当前可读账本范围（仅本人、未删除、启用）。
     * <p>ALL：每次重新解析当前用户全部启用账本，零账本返回空列表（真空态，不 fallback）。
     * SELECTED：自选列表必须非空、无重复、全部为本人启用账本；任一停用/不存在/非本人整组拒绝，
     * 统一抛 {@code LEDGER_SCOPE_INVALID}，不暴露归属。固定自选不会因集合恰好等于全部启用账本而自动变为 ALL。
     *
     * @param scope     范围（ALL/SELECTED）
     * @param ledgerIds 自选账本编号（wire 字符串；仅 SELECTED 必填）
     * @return 实际可读账本列表（ALL 按 sort、id 升序；SELECTED 保持请求顺序）
     */
    List<Ledger> resolveReadableLedgerScope(String scope, List<String> ledgerIds);

}