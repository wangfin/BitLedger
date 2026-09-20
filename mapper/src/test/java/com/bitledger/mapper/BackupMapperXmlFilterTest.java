package com.bitledger.mapper;

import com.bitledger.mapper.resource.MapperXmlLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BackupMapper 物理行计数 SQL 结构回归测试
 * <p>无轻量数据库测试基础：不新增容器/不连库，直接加载 {@code BackupMapper.xml} 源文本断言：
 * "仅导入到新建空账本"校验使用原生 SQL 统计<b>所有物理行</b>（含 deleted=0/1），
 * 不经过 MP 逻辑删除拦截——9 张表全部按 ledger_id 过滤且<b>不含 deleted 过滤</b>，
 * category 只统计 ledger_id=目标账本（不含全局预置 ledger_id=0）。
 * <p>限制：这是 SQL 文本断言（结构级），不验证真实 MySQL 执行结果；端到端行为仍需运行时联调。
 */
class BackupMapperXmlFilterTest {

    private static final String COUNT_SQL =
            MapperXmlLoader.loadSelectBody("mapper/BackupMapper.xml", "countLedgerPhysicalData");

    @Test
    void countSql_exists() {
        assertNotNull(COUNT_SQL, "countLedgerPhysicalData SQL 必须存在");
    }

    @Test
    void countSql_coversAllNineLedgerScopedTables() {
        // 九张业务表全部纳入物理行统计（与"仅导入到新建空账本"检查范围一致）
        assertTrue(COUNT_SQL.contains("FROM wallet WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM category WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM bill WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM budget WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM tag WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM category_keyword WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM recurring_rule WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM wishlist WHERE ledger_id"));
        assertTrue(COUNT_SQL.contains("FROM bill_attachment WHERE ledger_id"));
    }

    @Test
    void countSql_countsAllPhysicalRows_includingDeletedHistory() {
        // 统计物理行（deleted=0/1 全含）：9 张表均不得出现 deleted 过滤
        // （MP 逻辑删除拦截会追加 deleted=0，漏掉只剩 deleted=1 历史行的非空账本）
        assertFalse(COUNT_SQL.contains("deleted"), "物理行计数不得含 deleted 过滤（含 deleted=0/1 全部物理行）");
    }

    @Test
    void countSql_categoryExcludesPresetLedgerZero() {
        // category 只统计 ledger_id=目标账本，不含全局预置分类（ledger_id=0）
        assertTrue(COUNT_SQL.contains("FROM category WHERE ledger_id = #{ledgerId}"),
                "category 只统计 ledger_id=目标账本，不得包含 ledger_id=0 预置分类");
    }

    @Test
    void countSql_isReadOnlySelect() {
        // 只读语义：无 INSERT/UPDATE/DELETE/ALTER/DROP/CREATE，不修改表结构与数据
        String upper = COUNT_SQL.toUpperCase();
        assertFalse(upper.contains("INSERT"), "不得含写语句");
        assertFalse(upper.contains("UPDATE"), "不得含写语句");
        assertFalse(upper.contains("DELETE"), "不得含写语句");
        assertFalse(upper.contains("ALTER"), "不得含表结构变更");
        assertFalse(upper.contains("DROP"), "不得含表结构变更");
        assertFalse(upper.contains("CREATE"), "不得含表结构变更");
    }

}
