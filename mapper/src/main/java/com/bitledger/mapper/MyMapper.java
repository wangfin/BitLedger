package com.bitledger.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 通用 Mapper 基类，所有 Mapper 继承此接口即可获得增删改查
 *
 * @param <T> 实体类型
 */
public interface MyMapper<T> extends BaseMapper<T> {

}
