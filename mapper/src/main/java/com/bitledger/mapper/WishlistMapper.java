package com.bitledger.mapper;

import com.bitledger.pojo.Wishlist;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * 愿望清单 Mapper
 */
@Mapper
public interface WishlistMapper extends BaseMapperX<Wishlist> {

    /**
     * 查同名且已逻辑删除的愿望（绕过 MP 逻辑删除拦截，用于删除后重建时复用历史行）
     *
     * @param ledgerId 账本编号
     * @param name     愿望名称
     * @return 已逻辑删除的同名愿望；无则返回 null
     */
    @Select("SELECT * FROM wishlist WHERE ledger_id = #{ledgerId} AND name = #{name} AND deleted = b'1' LIMIT 1")
    Wishlist selectDeletedByLedgerName(@Param("ledgerId") Long ledgerId, @Param("name") String name);

    /**
     * 恢复（复用）已逻辑删除的愿望行：deleted 置回 0，并覆写目标/已存/截止/状态/备注
     *
     * @param wishlist 愿望实体（须含 id，业务字段取新值）
     * @return 影响行数
     */
    @Update("UPDATE wishlist SET target_amount = #{targetAmount}, saved_amount = #{savedAmount}, " +
            "deadline = #{deadline}, status = #{status}, remark = #{remark}, " +
            "deleted = b'0', update_time = now() WHERE id = #{id}")
    int restoreById(Wishlist wishlist);

    /**
     * 原子更新已存金额：saved_amount = saved_amount + delta，
     * 并在 SQL 内同步维护状态（>= 目标自动置已完成，取钱后自动回进行中），
     * 保证扣除后已存金额不为负。
     *
     * @param id    愿望编号
     * @param delta 金额增量（正数存、负数取）
     * @return 影响行数，0 表示愿望不存在或取款后已存金额为负
     */
    @Update("UPDATE wishlist SET saved_amount = saved_amount + #{delta}, " +
            "status = IF(saved_amount + #{delta} >= target_amount, 1, 0), update_time = now() " +
            "WHERE id = #{id} AND deleted = 0 AND saved_amount + #{delta} >= 0")
    int addSavedAmount(@Param("id") Long id, @Param("delta") BigDecimal delta);

}
