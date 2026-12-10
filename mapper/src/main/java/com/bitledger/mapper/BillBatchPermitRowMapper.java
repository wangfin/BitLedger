package com.bitledger.mapper;

import com.bitledger.pojo.BillBatchPermitRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 批量账单一次性许可行 Mapper。
 */
@Mapper
public interface BillBatchPermitRowMapper extends BaseMapperX<BillBatchPermitRow> {

    /**
     * 读取某许可的全部绑定行（稳定行号顺序）。
     */
    @Select("SELECT * FROM bill_batch_permit_row WHERE permit_id = #{permitId} AND deleted = 0 ORDER BY row_no ASC")
    List<BillBatchPermitRow> selectByPermitId(@Param("permitId") Long permitId);
}
