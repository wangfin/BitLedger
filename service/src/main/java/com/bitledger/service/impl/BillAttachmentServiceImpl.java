package com.bitledger.service.impl;

import cn.hutool.core.util.StrUtil;
import cn.hutool.core.util.IdUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillAttachmentMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillAttachment;
import com.bitledger.pojo.vo.BillAttachmentVO;
import com.bitledger.service.BillAttachmentService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 账单图片/小票附件 Service 实现
 */
@Service
@Slf4j
public class BillAttachmentServiceImpl implements BillAttachmentService {

    /**
     * 单账单附件数量上限
     */
    private static final int ATTACHMENT_LIMIT = 9;

    /**
     * 附件大小上限（5MB）
     */
    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024L;

    /**
     * 支持的文件扩展名
     */
    private static final String[] SUPPORTED_EXTS = {"jpg", "jpeg", "png", "webp"};

    /**
     * URL 前缀，与存储根目录 storagePath 对应；落盘/删除时需去掉该前缀。
     * <p>仅为后端内部路径解析用，绝不拼进对外 VO（VO 只暴露受认证下载端点）。
     */
    private static final String ATTACHMENT_URL_PREFIX = "/attachment/";

    /**
     * 受认证下载地址前缀（不含 token），与 {@link BillAttachmentController} 下载端点一致
     */
    private static final String ATTACHMENT_DOWNLOAD_URL_PREFIX = "/bill/attachment/download?id=";

    @Resource
    private BillAttachmentMapper billAttachmentMapper;

    @Resource
    private BillMapper billMapper;

    @Resource
    private LedgerService ledgerService;

    /**
     * 附件存储根目录
     */
    @Value("${bitledger.file.storage-path}")
    private String storagePath;

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public BillAttachmentVO uploadAttachment(byte[] fileBytes, String filename, Long billId) {
        // 校验账单存在并校验账本归属
        Bill bill = billMapper.selectById(billId);
        if (bill == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(bill.getLedgerId());
        // 单账单图片数上限兜底（前端已拦截，后端防绕过）
        Long count = billAttachmentMapper.selectCount(new LambdaQueryWrapperX<BillAttachment>()
                .eq(BillAttachment::getBillId, billId));
        if (count != null && count >= ATTACHMENT_LIMIT) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_COUNT_EXCEED);
        }
        // 校验文件非空、格式、大小
        validateFile(fileBytes, filename);
        // 构造相对存储路径：/attachment/yyyyMM/{ledgerId}/{uuid}.{ext}
        String ext = extractExt(filename);
        String datePath = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMM"));
        String uuid = IdUtil.fastSimpleUUID();
        String relativePath = "/attachment/" + datePath + "/" + bill.getLedgerId() + "/" + uuid + "." + ext;
        // 写入磁盘：URL 的 /attachment/** 段与存储根目录 storagePath 对应，落盘时去掉该前缀
        Path absolutePath = resolveAbsolutePath(relativePath);
        try {
            Files.createDirectories(absolutePath.getParent());
            Files.write(absolutePath, fileBytes);
        } catch (IOException e) {
            log.error("[uploadAttachment] 附件写入磁盘失败 billId={} path={}", billId, relativePath, e);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_EMPTY);
        }
        // 落库
        BillAttachment attachment = new BillAttachment();
        attachment.setLedgerId(bill.getLedgerId());
        attachment.setBillId(billId);
        attachment.setFileName(filename);
        attachment.setFilePath(relativePath);
        attachment.setFileSize((long) fileBytes.length);
        try {
            billAttachmentMapper.insert(attachment);
        } catch (RuntimeException e) {
            // 落库失败：清理已落盘文件，避免产生孤儿文件
            deleteFileQuietly(relativePath);
            throw e;
        }
        return toVO(attachment);
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public List<BillAttachmentVO> listAttachments(Long billId) {
        // 校验账单存在并校验账本归属
        Bill bill = billMapper.selectById(billId);
        if (bill == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.RECORD_NOT_EXISTS);
        }
        ledgerService.validateLedgerOwner(bill.getLedgerId());
        List<BillAttachment> list = billAttachmentMapper.selectList(
                new LambdaQueryWrapperX<BillAttachment>()
                        .eq(BillAttachment::getBillId, billId)
                        .orderByAsc(BillAttachment::getId));
        List<BillAttachmentVO> result = new ArrayList<>();
        for (BillAttachment attachment : list) {
            result.add(toVO(attachment));
        }
        return result;
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteAttachment(Long id) {
        BillAttachment attachment = billAttachmentMapper.selectById(id);
        if (attachment == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_NOT_EXISTS);
        }
        // 按冗余 ledgerId 校验归属
        ledgerService.validateLedgerOwner(attachment.getLedgerId());
        // 先逻辑删 DB（主数据生效），事务提交后再物理删磁盘文件（避免 DB 回滚而文件先没了）
        billAttachmentMapper.deleteById(id);
        deleteFileAfterCommit(attachment.getFilePath());
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRED)
    public void deleteByBillId(Long billId) {
        List<BillAttachment> list = billAttachmentMapper.selectList(
                new LambdaQueryWrapperX<BillAttachment>()
                        .eq(BillAttachment::getBillId, billId));
        if (list.isEmpty()) {
            return;
        }
        // 先逻辑删记录，再逐个在事务提交后物理删文件
        billAttachmentMapper.delete(new LambdaQueryWrapperX<BillAttachment>()
                .eq(BillAttachment::getBillId, billId));
        for (BillAttachment attachment : list) {
            deleteFileAfterCommit(attachment.getFilePath());
        }
    }

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public org.springframework.core.io.Resource loadAttachment(Long id) {
        BillAttachment attachment = billAttachmentMapper.selectById(id);
        if (attachment == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_NOT_EXISTS);
        }
        // 附件经所属账本 owner 校验（按冗余 ledgerId 校验归属）
        ledgerService.validateLedgerOwner(attachment.getLedgerId());
        Path absolutePath = resolveAbsolutePath(attachment.getFilePath());
        // 文件不存在抛业务错误（下载由前端捕获）
        if (!Files.exists(absolutePath)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_MISSING);
        }
        return new FileSystemResource(absolutePath);
    }

    /**
     * 校验上传附件非空、扩展名合法且大小不超过 5MB
     */
    private void validateFile(byte[] fileBytes, String filename) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_EMPTY);
        }
        if (fileBytes.length > MAX_FILE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_FORMAT_UNSUPPORTED);
        }
        String ext = extractExt(filename);
        boolean supported = false;
        for (String s : SUPPORTED_EXTS) {
            if (s.equals(ext)) {
                supported = true;
                break;
            }
        }
        if (!supported) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_FILE_FORMAT_UNSUPPORTED);
        }
    }

    /**
     * 提取小写扩展名（不含点），非法时返回空串
     */
    private String extractExt(String filename) {
        if (StrUtil.isBlank(filename)) {
            return "";
        }
        int idx = filename.lastIndexOf('.');
        if (idx < 0 || idx == filename.length() - 1) {
            return "";
        }
        return filename.substring(idx + 1).toLowerCase();
    }

    /**
     * 将相对路径（/attachment/xxx）解析为存储根目录内的绝对路径，并校验最终落在根目录内
     */
    private Path resolveAbsolutePath(String relativePath) {
        if (StrUtil.isBlank(relativePath) || !relativePath.startsWith(ATTACHMENT_URL_PREFIX)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_PATH_INVALID);
        }
        Path root = Path.of(storagePath).toAbsolutePath().normalize();
        Path target = root.resolve(relativePath.substring(ATTACHMENT_URL_PREFIX.length())).normalize();
        // 路径穿越校验：最终路径必须位于附件根目录内
        if (!target.startsWith(root)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.ATTACHMENT_PATH_INVALID);
        }
        return target;
    }

    /**
     * 在事务提交后物理删除磁盘文件（无活动事务时立即删除）；文件删除失败仅告警不阻断，不回滚已提交 DB
     *
     * @param relativePath 相对存储根目录的路径（/attachment/xxx）
     */
    private void deleteFileAfterCommit(String relativePath) {
        if (StrUtil.isBlank(relativePath)) {
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // 注册事务提交后同步回调：仅 commit 成功后删文件；rollback 则不删（DB 已回滚，文件保留）
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteFileQuietly(relativePath);
                }
            });
        } else {
            // 无活动事务：立即删除
            deleteFileQuietly(relativePath);
        }
    }

    /**
     * 物理删除磁盘文件，失败仅告警不阻断（逻辑删已保证主数据生效）
     */
    private void deleteFileQuietly(String relativePath) {
        if (StrUtil.isBlank(relativePath)) {
            return;
        }
        try {
            Files.deleteIfExists(resolveAbsolutePath(relativePath));
        } catch (Exception e) {
            log.warn("[deleteAttachment] 附件磁盘删除失败 path={}", relativePath, e);
        }
    }

    /**
     * 实体转 VO：url 只暴露受认证下载端点（不含 token/磁盘路径），内部磁盘路径仅留在实体/Service 内部
     */
    private BillAttachmentVO toVO(BillAttachment attachment) {
        BillAttachmentVO vo = new BillAttachmentVO();
        vo.setId(attachment.getId());
        vo.setLedgerId(attachment.getLedgerId());
        vo.setBillId(attachment.getBillId());
        vo.setFileName(attachment.getFileName());
        vo.setFileSize(attachment.getFileSize());
        vo.setUrl(ATTACHMENT_DOWNLOAD_URL_PREFIX + attachment.getId());
        vo.setCreateTime(attachment.getCreateTime());
        return vo;
    }

}
