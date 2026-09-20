package com.bitledger.mapper;

import com.bitledger.pojo.BillTag;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 账单标签关联 Mapper
 */
@Mapper
public interface BillTagMapper extends BaseMapperX<BillTag> {

    /**
     * 查某账单-某标签下已逻辑删除的关联行（绕过 MP 逻辑删除拦截，用于多次增删时复用历史行，避免 uk_bill_tag 冲突）
     *
     * @param billId 账单编号
     * @param tagId  标签编号
     * @return 已逻辑删除的关联行；无则返回 null
     */
    @Select("SELECT * FROM bill_tag WHERE bill_id = #{billId} AND tag_id = #{tagId} AND deleted = b'1' LIMIT 1")
    BillTag selectDeletedByBillTag(@Param("billId") Long billId, @Param("tagId") Long tagId);

    /**
     * 查某账本-账单-标签下已逻辑删除的关联行（备份导入专用，按目标账本+新账单+新标签三重限定，杜绝跨账本复用历史行）
     *
     * @param ledgerId 目标账本编号
     * @param billId   重映射后的目标账单编号
     * @param tagId    重映射后的目标标签编号
     * @return 已逻辑删除的关联行；无则返回 null
     */
    @Select("SELECT * FROM bill_tag WHERE ledger_id = #{ledgerId} AND bill_id = #{billId} AND tag_id = #{tagId} AND deleted = b'1' LIMIT 1")
    BillTag selectDeletedByLedgerBillTag(@Param("ledgerId") Long ledgerId, @Param("billId") Long billId,
                                         @Param("tagId") Long tagId);

    /**
     * 恢复（复用）已逻辑删除的账单标签关联行：deleted 置回 0
     *
     * @param id 关联行编号
     * @return 影响行数
     */
    @Update("UPDATE bill_tag SET deleted = b'0', update_time = now() WHERE id = #{id}")
    int restoreById(@Param("id") Long id);

}
