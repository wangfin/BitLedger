package com.bitledger.mapper;

import com.bitledger.pojo.Wallet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * 钱包 Mapper
 */
@Mapper
public interface WalletMapper extends BaseMapperX<Wallet> {

    /**
     * 原子更新钱包余额：balance = balance + delta
     *
     * @param id    钱包编号
     * @param delta 余额增量（正数加、负数减）
     * @return 影响行数，0 表示钱包不存在
     */
    @Update("UPDATE wallet SET balance = balance + #{delta}, update_time = now() WHERE id = #{id}")
    int addBalance(@Param("id") Long id, @Param("delta") BigDecimal delta);

}
