package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 账本
 */
@TableName("ledger")
@Data
@EqualsAndHashCode(callSuper = true)
public class Ledger extends BaseDO {

    /**
     * 账本编号
     */
    private Long id;

    /**
     * 所属用户编号
     */
    private Long userId;

    /**
     * 账本名称
     */
    private String name;

    /**
     * 备注
     */
    private String remark;

    /**
     * 排序
     */
    private Integer sort;

    /**
     * 状态（0开启 1关闭）
     */
    private Integer status;

}