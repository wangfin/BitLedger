package com.bitledger.mapper;

import com.bitledger.pojo.BillBatchPermit;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 批量账单一次性许可 Mapper。
 */
@Mapper
public interface BillBatchPermitMapper extends BaseMapperX<BillBatchPermit> {

    /**
     * 按派生草稿锁定许可（apply 与消费同事务）。
     */
    @Select("SELECT * FROM bill_batch_permit WHERE derived_batch_id = #{batchId} AND deleted = 0 FOR UPDATE")
    BillBatchPermit selectByDerivedBatchIdForUpdate(@Param("batchId") Long batchId);

    /**
     * 按许可编号锁定（撤销与消费互斥）。
     */
    @Select("SELECT * FROM bill_batch_permit WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    BillBatchPermit selectByIdForUpdate(@Param("id") Long id);
}
