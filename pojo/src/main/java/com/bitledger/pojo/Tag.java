package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 标签
 */
@TableName("tag")
@Data
@EqualsAndHashCode(callSuper = true)
public class Tag extends BaseDO {

    /**
     * 标签编号
     */
    private Long id;

    /**
     * 所属账本编号
     */
    private Long ledgerId;

    /**
     * 标签名称
     */
    private String name;

}