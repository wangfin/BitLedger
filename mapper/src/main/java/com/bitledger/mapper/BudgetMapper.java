package com.bitledger.mapper;

import com.bitledger.pojo.Budget;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 预算 Mapper
 */
@Mapper
public interface BudgetMapper extends BaseMapperX<Budget> {

    /**
     * 统计某账本某月某分类的支出合计（支出 type=1）
     *
     * @param ledgerId   账本编号
     * @param categoryId 分类编号
     * @param monthStart 月份开始时间（含）
     * @param monthEnd   月份结束时间（不含）
     * @return 支出合计，无数据时返回 0
     */
    BigDecimal selectSpentByCategory(@Param("ledgerId") Long ledgerId, @Param("categoryId") Long categoryId, @Param("monthStart") LocalDateTime monthStart, @Param("monthEnd") LocalDateTime monthEnd);

    /**
     * 统计某账本某月全部支出合计（支出 type=1）
     *
     * @param ledgerId   账本编号
     * @param monthStart 月份开始时间（含）
     * @param monthEnd   月份结束时间（不含）
     * @return 支出合计，无数据时返回 0
     */
    BigDecimal selectSpentTotal(@Param("ledgerId") Long ledgerId, @Param("monthStart") LocalDateTime monthStart, @Param("monthEnd") LocalDateTime monthEnd);

    /**
     * 查同自然键（账本+月份+分类）已逻辑删除的预算（绕过 MP 逻辑删除拦截，用于删除后重建时复用历史行）。
     * <p>categoryId 为空（整账本总预算）时按 <code>category_id IS NULL</code> 匹配，
     * 不能使用 <code>eq(null)</code> 生成 <code>category_id = null</code>（恒不命中的错误语义）。
     *
     * @param ledgerId   账本编号
     * @param month      预算月份
     * @param categoryId 分类编号（可为空=整账本总预算）
     * @return 已逻辑删除的同自然键预算；无则返回 null
     */
    @Select({"<script>",
            "SELECT * FROM budget",
            "WHERE ledger_id = #{ledgerId} AND month = #{month} AND deleted = b'1'",
            "<choose>",
            "<when test='categoryId == null'>AND category_id IS NULL</when>",
            "<otherwise>AND category_id = #{categoryId}</otherwise>",
            "</choose>",
            "LIMIT 1",
            "</script>"})
    Budget selectDeletedByLedgerMonthCategory(@Param("ledgerId") Long ledgerId, @Param("month") String month, @Param("categoryId") Long categoryId);

    /**
     * 恢复（复用）已逻辑删除的预算行：deleted 置回 0，并覆写月份/金额/分类
     *
     * @param budget 预算实体（须含 id，业务字段取新值）
     * @return 影响行数
     */
    @Update("UPDATE budget SET month = #{month}, amount = #{amount}, category_id = #{categoryId}, deleted = b'0', update_time = now() WHERE id = #{id}")
    int restoreById(Budget budget);

}