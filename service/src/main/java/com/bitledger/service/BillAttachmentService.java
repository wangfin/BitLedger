package com.bitledger.service;

import com.bitledger.pojo.vo.BillAttachmentVO;

import java.util.List;

/**
 * 账单图片/小票附件 Service
 */
public interface BillAttachmentService {

    /**
     * 上传账单附件，写入磁盘并落库
     * <p>落盘后 DB insert 失败时清理磁盘文件（防孤儿文件）
     *
     * @param fileBytes 文件字节
     * @param filename  原始文件名（含扩展名）
     * @param billId    账单编号
     * @return 附件 VO（含访问 url）
     */
    BillAttachmentVO uploadAttachment(byte[] fileBytes, String filename, Long billId);

    /**
     * 获得某账单的附件列表（含全部访问信息）
     *
     * @param billId 账单编号
     * @return 附件列表
     */
    List<BillAttachmentVO> listAttachments(Long billId);

    /**
     * 删除指定附件（先逻辑删 DB，事务提交后再物理删磁盘文件）
     *
     * @param id 附件编号
     */
    void deleteAttachment(Long id);

    /**
     * 删除某账单的全部附件（级联删除，供删除账单时调用；先逻辑删 DB，事务提交后再物理删文件）
     *
     * @param billId 账单编号
     */
    void deleteByBillId(Long billId);

    /**
     * 读取附件文件内容供受认证下载
     * <p>按附件 id 查记录，经附件所属账本 owner 校验后输出文件；
     * 文件不存在抛 {@code ATTACHMENT_FILE_MISSING} 业务错误
     *
     * @param id 附件编号
     * @return 磁盘文件资源（ContentType/ContentLength 由调用方设置）
     */
    org.springframework.core.io.Resource loadAttachment(Long id);
}
