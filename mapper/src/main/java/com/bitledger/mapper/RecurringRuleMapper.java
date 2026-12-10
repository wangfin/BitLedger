package com.bitledger.mapper;

import com.bitledger.pojo.RecurringRule;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 周期记账规则 Mapper
 */
@Mapper
public interface RecurringRuleMapper extends BaseMapperX<RecurringRule> {

    /**
     * 微信钱包一次性合并迁移：统计仍指向旧钱包的有效周期规则（软删规则不参与生成，保持原样）。
     */
    @Select("SELECT COUNT(*) FROM recurring_rule WHERE ledger_id = #{ledgerId} AND wallet_id = #{walletId} AND deleted = 0")
    int countActiveByWallet(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId);

    /**
     * 微信钱包一次性合并迁移：把有效周期规则切换到目标钱包，保留期次日志/最近生成时间等其它字段。
     */
    @Update("UPDATE recurring_rule SET wallet_id = #{targetId}, update_time = now() "
            + "WHERE ledger_id = #{ledgerId} AND wallet_id = #{walletId} AND deleted = 0")
    int moveActiveWallet(@Param("ledgerId") Long ledgerId, @Param("walletId") Long walletId,
                         @Param("targetId") Long targetId);

}