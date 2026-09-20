package com.bitledger.mapper;

import com.bitledger.pojo.CategoryKeyword;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 分类关键词映射 Mapper
 */
@Mapper
public interface CategoryKeywordMapper extends BaseMapperX<CategoryKeyword> {

    /**
     * 查同名且已逻辑删除的关键词规则（绕过 MP 逻辑删除拦截，用于删除后重建时复用历史行）
     *
     * @param ledgerId 账本编号
     * @param keyword  关键词
     * @return 已逻辑删除的同关键词规则；无则返回 null
     */
    @Select("SELECT * FROM category_keyword WHERE ledger_id = #{ledgerId} AND keyword = #{keyword} AND deleted = b'1' LIMIT 1")
    CategoryKeyword selectDeletedByLedgerKeyword(@Param("ledgerId") Long ledgerId, @Param("keyword") String keyword);

    /**
     * 恢复（复用）已逻辑删除的关键词规则行：deleted 置回 0，并覆写映射分类与排序
     *
     * @param id         关键词规则编号
     * @param categoryId 映射分类编号
     * @param sort       排序
     * @return 影响行数
     */
    @Update("UPDATE category_keyword SET category_id = #{categoryId}, sort = #{sort}, deleted = b'0', update_time = now() WHERE id = #{id}")
    int restoreById(@Param("id") Long id, @Param("categoryId") Long categoryId, @Param("sort") Integer sort);

}
