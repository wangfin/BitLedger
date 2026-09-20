package com.bitledger.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 备份专用 Mapper
 * <p>只承载备份/恢复所需的绕过 MP 逻辑删除拦截的原生 SQL；无对应业务表，不继承
 * {@link BaseMapperX}，不提供任何通用 CRUD 方法（避免为 Object 类型注册 MP 基础方法）。
 */
@Mapper
public interface BackupMapper {

    /**
     * 统计目标账本在 9 张业务表上的物理行总数（存在性/总数查询）。
     * <p>用原生 SQL 统计<b>所有物理行</b>（含 deleted=0/1），不经过 MP 逻辑删除拦截：
     * 目标账本只要存在任何物理数据（哪怕只剩 deleted=1 的历史行）即视为非空，拒绝备份导入。
     * category 仅统计 ledger_id=目标账本（不含全局预置 ledger_id=0）。
     *
     * @param ledgerId 目标账本编号
     * @return 9 张表物理行总数；无任何数据返回 0
     */
    Long countLedgerPhysicalData(@Param("ledgerId") Long ledgerId);

}
