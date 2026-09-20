package com.bitledger.pojo;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 账单图片/小票附件
 */
@TableName("bill_attachment")
@Data
@EqualsAndHashCode(callSuper = true)
public class BillAttachment extends BaseDO {

    /**
     * 附件编号
     */
    private Long id;

    /**
     * 所属账本编号（冗余，用于校验归属）
     */
    private Long ledgerId;

    /**
     * 账单编号
     */
    private Long billId;

    /**
     * 原始文件名
     */
    private String fileName;

    /**
     * 相对存储根目录的存储路径（/attachment/yyyyMM/ledgerId/uuid.ext）
     */
    private String filePath;

    /**
     * 文件大小（字节）
     */
    private Long fileSize;

}