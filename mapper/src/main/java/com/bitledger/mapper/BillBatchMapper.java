package com.bitledger.mapper;

import com.bitledger.pojo.BillBatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 批量账单草稿批次 Mapper
 */
@Mapper
public interface BillBatchMapper extends BaseMapperX<BillBatch> {

    /**
     * 该 owner/账本/来源类型下已登记过的来源账户别名（签发时用于同源跨别名摘要；结果有界）。
     */
    @Select("SELECT DISTINCT source_account_alias FROM bill_batch FORCE INDEX (idx_bill_batch_owner) "
            + "WHERE user_id = #{userId} AND ledger_id = #{ledgerId} AND source_type = #{sourceType} "
            + "AND deleted = 0 ORDER BY source_account_alias LIMIT 51")
    List<String> selectRegisteredAliases(@Param("userId") Long userId,
                                         @Param("ledgerId") Long ledgerId,
                                         @Param("sourceType") String sourceType);

    /**
     * 锁定批次行（确认/修订时串行化同一批次）
     */
    @Select("SELECT * FROM bill_batch WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    BillBatch selectByIdForUpdate(@Param("id") Long id);
}
