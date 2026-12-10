package com.bitledger.mapper;

import com.bitledger.pojo.Ledger;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 账本 Mapper
 */
@Mapper
public interface LedgerMapper extends BaseMapperX<Ledger> {

    /**
     * 锁定当前用户全部未删除账本（含停用），用于整组排序校验与写入。
     * <p>使用 idx_user_id 锁定该用户范围，阻止并发新增/停用/删除/单项修改在该事务提交前穿插。
     *
     * @param userId 用户编号
     * @return 当前用户未删除账本
     */
    @Select("SELECT * FROM ledger FORCE INDEX (idx_user_id) "
            + "WHERE user_id = #{userId} AND deleted = 0 ORDER BY id FOR UPDATE")
    List<Ledger> selectByUserIdForUpdate(@Param("userId") Long userId);

    /**
     * 锁定单条账本（更新前读取旧值，避免先读后写被并发覆盖）。
     *
     * @param id 账本编号
     * @return 账本实体，不存在/已删除时返回 null
     */
    @Select("SELECT * FROM ledger WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    Ledger selectByIdForUpdate(@Param("id") Long id);

    /**
     * 按旧排序值原子更新账本排序；owner/启用/未删除/旧值任一不匹配均不更新。
     *
     * @param id           账本编号
     * @param userId       所属用户编号
     * @param newSort      目标排序值
     * @param expectedSort 客户端看到的旧排序值
     * @return 影响行数，0 表示归属/状态/旧值已变化
     */
    @Update("UPDATE ledger SET sort = #{newSort}, update_time = now() "
            + "WHERE id = #{id} AND user_id = #{userId} AND status = 0 AND deleted = 0 "
            + "AND sort = #{expectedSort}")
    int updateSortIfExpected(@Param("id") Long id, @Param("userId") Long userId,
                             @Param("newSort") Integer newSort, @Param("expectedSort") Integer expectedSort);

}
