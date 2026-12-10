package com.bitledger.mapper;

import com.bitledger.pojo.Wallet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

/**
 * 钱包 Mapper
 */
@Mapper
public interface WalletMapper extends BaseMapperX<Wallet> {

    /**
     * 锁定钱包行（受限补录复核钱包类型/归属后避免并发改型）。
     */
    @org.apache.ibatis.annotations.Select("SELECT w.*, w.`group` AS group_type FROM wallet w "
            + "WHERE w.id = #{id} AND w.deleted = 0 FOR UPDATE")
    Wallet selectByIdForUpdate(@Param("id") Long id);

    /**
     * 原子更新钱包余额：balance = balance + delta
     *
     * @param id    钱包编号
     * @param delta 余额增量（正数加、负数减）
     * @return 影响行数，0 表示钱包不存在
     */
    @Update("UPDATE wallet SET balance = balance + #{delta}, update_time = now() WHERE id = #{id}")
    int addBalance(@Param("id") Long id, @Param("delta") BigDecimal delta);

    /**
     * 一次性合并迁移：仅向同账本仍启用的钱包原子加余额（防迁移后仍写入旧钱包）。
     *
     * @param id       目标钱包编号
     * @param ledgerId 所属账本编号（隔离条件）
     * @param delta    余额增量
     * @return 影响行数，0 表示钱包不存在/已停用/跨账本
     */
    @Update("UPDATE wallet SET balance = balance + #{delta}, update_time = now() "
            + "WHERE id = #{id} AND ledger_id = #{ledgerId} AND status = 0 AND deleted = 0")
    int addBalanceToActive(@Param("id") Long id, @Param("ledgerId") Long ledgerId,
                           @Param("delta") BigDecimal delta);

    /**
     * 一次性合并迁移：旧钱包余额归零并停用；余额必须在迁移事务内仍与快照一致。
     *
     * @param id              旧钱包编号
     * @param ledgerId        所属账本编号（隔离条件）
     * @param expectedBalance 迁移前余额快照
     * @return 影响行数，0 表示余额/状态已变化
     */
    @Update("UPDATE wallet SET balance = 0.00, status = 1, update_time = now() "
            + "WHERE id = #{id} AND ledger_id = #{ledgerId} AND balance = #{expectedBalance} "
            + "AND status = 0 AND deleted = 0")
    int retireIfBalanceUnchanged(@Param("id") Long id, @Param("ledgerId") Long ledgerId,
                                 @Param("expectedBalance") BigDecimal expectedBalance);

    /**
     * 一次性合并迁移：仅当名称与快照一致时改名，保持 id/账单/余额不变。
     *
     * @param id       钱包编号
     * @param ledgerId 所属账本编号（隔离条件）
     * @param fromName 迁移前名称
     * @param toName   目标名称
     * @return 影响行数，0 表示名称已变化/钱包不存在
     */
    @Update("UPDATE wallet SET name = #{toName}, update_time = now() "
            + "WHERE id = #{id} AND ledger_id = #{ledgerId} AND name = #{fromName} "
            + "AND status = 0 AND deleted = 0")
    int renameIfExpected(@Param("id") Long id, @Param("ledgerId") Long ledgerId,
                         @Param("fromName") String fromName, @Param("toName") String toName);

    /**
     * 一次读取多账本的全部未删除钱包（带账本 owner 守卫，避免仅凭客户端 ledgerId 越权）。
     * <p>调用方保证 ledgerIds 非空；结果按 ledger_id、group、id 升序，供服务层按账本分组。
     *
     * @param userId    当前登录用户编号
     * @param ledgerIds 已通过 strict scope 校验的账本编号集合
     * @return 当前用户在这些账本下的钱包
     */
    List<Wallet> selectListByLedgerIdsAndOwner(@Param("userId") Long userId,
                                               @Param("ledgerIds") List<Long> ledgerIds);

}
