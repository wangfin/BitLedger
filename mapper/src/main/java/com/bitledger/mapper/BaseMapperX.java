package com.bitledger.mapper;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.bitledger.pojo.BaseDO;
import com.bitledger.utils.PageParam;
import com.bitledger.utils.PageResult;

import java.util.List;

/**
 * 在 MyBatis Plus 的 BaseMapper 的基础上拓展
 *
 * @param <T> 实体类型
 */
public interface BaseMapperX<T extends BaseDO> extends MyMapper<T> {

    /**
     * 分页查询，支持不分页（pageSize 传 PAGE_SIZE_NONE）
     */
    default PageResult<T> selectPage(PageParam pageParam, Wrapper<T> queryWrapper) {
        // 特殊：不分页，直接查询全部
        if (PageParam.PAGE_SIZE_NONE.equals(pageParam.getPageSize())) {
            List<T> list = selectList(queryWrapper);
            return new PageResult<>(list, (long) list.size());
        }
        // 分页查询
        Page<T> page = new Page<>(pageParam.getPageNo(), pageParam.getPageSize());
        IPage<T> result = selectPage(page, queryWrapper);
        return new PageResult<>(result.getRecords(), result.getTotal());
    }

    default T selectOne(SFunction<T, ?> field, Object value) {
        return selectOne(new LambdaQueryWrapperX<T>().eq(field, value));
    }

    default Long selectCount() {
        return selectCount(new LambdaQueryWrapperX<T>());
    }

    default Long selectCount(SFunction<T, ?> field, Object value) {
        return selectCount(new LambdaQueryWrapperX<T>().eq(field, value));
    }

    default List<T> selectList() {
        return selectList(new LambdaQueryWrapperX<T>());
    }

    default List<T> selectList(SFunction<T, ?> field, Object value) {
        return selectList(new LambdaQueryWrapperX<T>().eq(field, value));
    }

}
