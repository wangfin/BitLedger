package com.bitledger.mapper;

import com.bitledger.mapper.resource.MapperXmlLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * StatsMapper 过滤条件静态回归（里程碑 3 返修）
 * <p>无轻量数据库测试基础：不新增容器/不连库，直接加载 {@code StatsMapper.xml} 源文本断言
 * 场景复用的 summary/分类/标签统计口径只含 type1/2、exclude_from_stat=0、deleted=0。
 * <p>限制：这是 SQL 文本断言（结构级），不验证真实 MySQL 执行结果；端到端统计口径
 * 仍需运行时联调（启动应用 + MySQL）。
 */
class StatsMapperXmlFilterTest {

    private static final String SELECT_SUMMARY_SQL =
            MapperXmlLoader.loadSelectBody("mapper/StatsMapper.xml", "selectSummary");
    private static final String SELECT_CATEGORY_SQL =
            MapperXmlLoader.loadSelectBody("mapper/StatsMapper.xml", "selectCategorySummary");
    private static final String SELECT_TREND_SQL =
            MapperXmlLoader.loadSelectBody("mapper/StatsMapper.xml", "selectTrend");
    private static final String SELECT_TAG_SQL =
            MapperXmlLoader.loadSelectBody("mapper/StatsMapper.xml", "selectTagSummary");

    @Test
    void summary_containsSummaryScopeFilters() {
        assertNotNull(SELECT_SUMMARY_SQL);
        // 只统计 type1/2（CASE WHEN 显式判 1/2，其他类型不计入金额）
        assertTrue(SELECT_SUMMARY_SQL.contains("b.type = 1"));
        assertTrue(SELECT_SUMMARY_SQL.contains("b.type = 2"));
        // 排除不计入收支
        assertTrue(SELECT_SUMMARY_SQL.contains("b.exclude_from_stat = 0"));
        // 逻辑删除
        assertTrue(SELECT_SUMMARY_SQL.contains("b.deleted = 0"));
    }

    @Test
    void categorySummary_containsSummaryScopeFilters() {
        assertNotNull(SELECT_CATEGORY_SQL);
        assertTrue(SELECT_CATEGORY_SQL.contains("b.type = #{type}"));
        assertTrue(SELECT_CATEGORY_SQL.contains("b.exclude_from_stat = 0"));
        assertTrue(SELECT_CATEGORY_SQL.contains("b.deleted = 0"));
    }

    @Test
    void trend_containsSummaryScopeFilters() {
        assertNotNull(SELECT_TREND_SQL);
        assertTrue(SELECT_TREND_SQL.contains("b.type = 1"));
        assertTrue(SELECT_TREND_SQL.contains("b.type = 2"));
        assertTrue(SELECT_TREND_SQL.contains("b.exclude_from_stat = 0"));
        assertTrue(SELECT_TREND_SQL.contains("b.deleted = 0"));
    }

    @Test
    void tagSummary_containsSummaryScopeFilters() {
        assertNotNull(SELECT_TAG_SQL);
        assertTrue(SELECT_TAG_SQL.contains("b.type = #{type}"));
        assertTrue(SELECT_TAG_SQL.contains("b.exclude_from_stat = 0"));
        assertTrue(SELECT_TAG_SQL.contains("b.deleted = 0"));
    }

}
