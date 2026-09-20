package com.bitledger.pojo.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 账单图片/小票附件 出参对象
 */
@Data
public class BillAttachmentVO {

    /**
     * 附件编号
     */
    private Long id;

    /**
     * 所属账本编号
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
     * 文件大小（字节）
     */
    private Long fileSize;

    /**
     * 受认证下载地址（相对路径），形如 {@code /bill/attachment/download?id={id}}。
     * <p>不含 token：调用方必须携带 Authorization 头获取文件内容（前端按附件 id 经
     * {@code web/src/utils/attachment.js} 的 loadAttachmentUrl(id) 受认证获取，token 不放 URL）。
     * <b>禁止把该地址直接用于裸 {@code <image>} 的 src</b>（image 无法带 Authorization 会 401）。
     * <p>附件内部磁盘存储路径只保留在实体/Service 内部，不对外暴露。
     */
    private String url;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}