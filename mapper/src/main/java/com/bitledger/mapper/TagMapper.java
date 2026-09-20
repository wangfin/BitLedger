package com.bitledger.mapper;

import com.bitledger.pojo.Tag;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 标签 Mapper
 */
@Mapper
public interface TagMapper extends BaseMapperX<Tag> {

    /**
     * 查同名且已逻辑删除的标签（绕过 MP 逻辑删除拦截，用于删除后重建时复用历史行）
     *
     * @param ledgerId 账本编号
     * @param name     标签名称
     * @return 已逻辑删除的同名标签；无则返回 null
     */
    @Select("SELECT * FROM tag WHERE ledger_id = #{ledgerId} AND name = #{name} AND deleted = b'1' LIMIT 1")
    Tag selectDeletedByLedgerName(@Param("ledgerId") Long ledgerId, @Param("name") String name);

    /**
     * 恢复（复用）已逻辑删除的标签行：deleted 置回 0
     *
     * @param id 标签编号
     * @return 影响行数
     */
    @Update("UPDATE tag SET deleted = b'0', update_time = now() WHERE id = #{id}")
    int restoreById(@Param("id") Long id);

}
