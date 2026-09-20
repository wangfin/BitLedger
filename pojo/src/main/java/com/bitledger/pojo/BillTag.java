package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 账单标签关联
 */
@TableName("bill_tag")
@Data
@EqualsAndHashCode(callSuper = true)
public class BillTag extends BaseDO {

    /**
     * 编号
     */
    private Long id;

    /**
     * 所属账本编号（冗余）
     */
    private Long ledgerId;

    /**
     * 账单编号
     */
    private Long billId;

    /**
     * 标签编号
     */
    private Long tagId;

}