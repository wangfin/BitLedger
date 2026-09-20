package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillAttachmentMapper;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LambdaQueryWrapperX;
import com.bitledger.pojo.Bill;
import com.bitledger.pojo.BillAttachment;
import com.bitledger.pojo.vo.BillAttachmentVO;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 附件 Service 安全与文件一致性回归测试（第 4 批 + 第 6 批）
 * <p>Mockito mock Mapper + 临时目录，不启动 Spring 容器、不连库。
 * 覆盖：本人可读/他人拒绝、insert 失败清理文件、删除文件行为、路径穿越校验、
 * VO 契约（url 为受认证下载端点、不含 /attachment/ 存储路径）。
 */
class BillAttachmentServiceImplTest {

    private BillAttachmentServiceImpl service;
    private BillAttachmentMapper billAttachmentMapper;
    private BillMapper billMapper;
    private LedgerService ledgerService;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() {
        service = new BillAttachmentServiceImpl();
        billAttachmentMapper = Mockito.mock(BillAttachmentMapper.class);
        billMapper = Mockito.mock(BillMapper.class);
        ledgerService = Mockito.mock(LedgerService.class);
        inject(service, "billAttachmentMapper", billAttachmentMapper);
        inject(service, "billMapper", billMapper);
        inject(service, "ledgerService", ledgerService);
        inject(service, "storagePath", tempDir.toString());
    }

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private BillAttachment attachment(long id, long ledgerId, long billId, String relativePath) {
        BillAttachment a = new BillAttachment();
        a.setId(id);
        a.setLedgerId(ledgerId);
        a.setBillId(billId);
        a.setFilePath(relativePath);
        return a;
    }

    private Path writeFile(String relative, byte[] bytes) {
        Path file = tempDir.resolve(relative).normalize();
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return file;
    }

    private long countRegularFiles() {
        try (Stream<Path> walk = Files.walk(tempDir)) {
            return walk.filter(Files::isRegularFile).count();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void loadAttachment_ownerReadsOk() {
        // 本人（归属校验通过）可读取附件
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/202609/10/uuid.png");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        writeFile("202609/10/uuid.png", new byte[]{1, 2, 3});
        org.springframework.core.io.Resource resource = service.loadAttachment(1L);
        assertTrue(resource.exists(), "本人应可读取附件");
        verify(ledgerService).validateLedgerOwner(10L);
    }

    @Test
    void loadAttachment_otherUserRejected() {
        // 他人账本：validateLedgerOwner 抛 FORBIDDEN 403，不得读取
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/202609/10/uuid.png");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        doThrow(ServiceExceptionUtil.exception(GlobalErrorCodeConstants.FORBIDDEN))
                .when(ledgerService).validateLedgerOwner(10L);
        ServiceException e = assertThrows(ServiceException.class, () -> service.loadAttachment(1L));
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), e.getCode());
    }

    @Test
    void loadAttachment_fileMissing_throwsBusinessError() {
        // 记录存在但磁盘文件不存在：抛 ATTACHMENT_FILE_MISSING 业务错误
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/202609/10/uuid.png");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        ServiceException e = assertThrows(ServiceException.class, () -> service.loadAttachment(1L));
        assertEquals(ErrorCodeConstants.ATTACHMENT_FILE_MISSING.getCode(), e.getCode());
    }

    @Test
    void loadAttachment_pathTraversal_rejected() {
        // 路径穿越（../ 越出根目录）在解析时拒绝，不落到磁盘访问
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/../../secret.txt");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        ServiceException e = assertThrows(ServiceException.class, () -> service.loadAttachment(1L));
        assertEquals(ErrorCodeConstants.ATTACHMENT_PATH_INVALID.getCode(), e.getCode());
    }

    @Test
    void uploadAttachment_insertFail_cleansUpFile() {
        // 落盘成功但 DB insert 失败：必须清理已落盘文件（防孤儿文件）
        Bill bill = new Bill();
        bill.setId(100L);
        bill.setLedgerId(10L);
        when(billMapper.selectById(100L)).thenReturn(bill);
        when(billAttachmentMapper.selectCount(any(LambdaQueryWrapperX.class))).thenReturn(0L);
        doThrow(new RuntimeException("db down")).when(billAttachmentMapper).insert(any(BillAttachment.class));

        assertThrows(RuntimeException.class, () -> service.uploadAttachment(new byte[]{1, 2, 3}, "a.png", 100L));
        assertEquals(0, countRegularFiles(), "insert 失败后应清理已落盘文件");
    }

    @Test
    void uploadAttachment_insertSucceeds_filePersisted() {
        // 正常上传：落盘 + 落库，文件保留
        Bill bill = new Bill();
        bill.setId(100L);
        bill.setLedgerId(10L);
        when(billMapper.selectById(100L)).thenReturn(bill);
        when(billAttachmentMapper.selectCount(any(LambdaQueryWrapperX.class))).thenReturn(0L);
        when(billAttachmentMapper.insert(any(BillAttachment.class))).thenReturn(1);

        service.uploadAttachment(new byte[]{1, 2, 3}, "a.png", 100L);
        assertEquals(1, countRegularFiles(), "insert 成功后文件应保留");
    }

    @Test
    void uploadAttachment_voUrl_isAuthDownloadEndpointNotStoragePath() {
        // 附件 VO 契约：url 必须返回受认证下载端点 /bill/attachment/download?id=，且不含 /attachment/ 存储路径；
        // 内部磁盘路径只保留在实体/Service 内部，不暴露给前端。
        Bill bill = new Bill();
        bill.setId(100L);
        bill.setLedgerId(10L);
        when(billMapper.selectById(100L)).thenReturn(bill);
        when(billAttachmentMapper.selectCount(any(LambdaQueryWrapperX.class))).thenReturn(0L);
        // insert 回填 id，使 VO 的下载端点能带出附件 id
        Mockito.doAnswer(inv -> {
            BillAttachment a = inv.getArgument(0);
            a.setId(7L);
            return 1;
        }).when(billAttachmentMapper).insert(any(BillAttachment.class));

        BillAttachmentVO vo = service.uploadAttachment(new byte[]{1, 2, 3}, "a.png", 100L);
        assertEquals("/bill/attachment/download?id=7", vo.getUrl(), "url 应为受认证下载端点（含附件 id，不含 token）");
        // 端点路径本身含 /attachment/ 子串（/bill/attachment/download），判据是不得以内部存储路径前缀 /attachment/ 开头
        assertFalse(vo.getUrl().startsWith("/attachment/"), "url 不得暴露 /attachment/ 内部存储路径前缀");
        assertFalse(vo.getUrl().contains("token"), "url 不得包含 token");
    }

    @Test
    void listAttachments_voUrl_isAuthDownloadEndpointNotStoragePath() {
        // 列表返回同样遵循 VO 契约：url 为受认证下载端点，不暴露 /attachment/ 存储路径
        Bill bill = new Bill();
        bill.setId(100L);
        bill.setLedgerId(10L);
        when(billMapper.selectById(100L)).thenReturn(bill);
        BillAttachment a = attachment(9L, 10L, 100L, "/attachment/202609/10/uuid.png");
        when(billAttachmentMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(
                Arrays.asList(a));

        List<BillAttachmentVO> list = service.listAttachments(100L);
        assertEquals(1, list.size());
        assertEquals("/bill/attachment/download?id=9", list.get(0).getUrl(),
                "url 应为受认证下载端点（含附件 id，不含 token）");
        // 端点路径本身含 /attachment/ 子串（/bill/attachment/download），判据是不得以内部存储路径前缀 /attachment/ 开头
        assertFalse(list.get(0).getUrl().startsWith("/attachment/"), "url 不得暴露 /attachment/ 内部存储路径前缀");
        assertFalse(list.get(0).getUrl().contains("token"), "url 不得包含 token");
    }

    @Test
    void deleteAttachment_noActiveTransaction_deletesFileImmediately() {
        // 无活动事务时：逻辑删 DB 后立即物理删文件
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/202609/10/uuid.png");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        Path file = writeFile("202609/10/uuid.png", new byte[]{1, 2, 3});
        when(billAttachmentMapper.deleteById(1L)).thenReturn(1);

        service.deleteAttachment(1L);

        verify(billAttachmentMapper).deleteById(1L);
        assertFalse(Files.exists(file), "无活动事务时文件应立即删除");
    }

    @Test
    void deleteByBillId_cascadeDeletesFiles() {
        // 按账单级联删除：先逻辑删 DB，随后物理删全部附件文件
        BillAttachment a1 = attachment(1L, 10L, 100L, "/attachment/202609/10/u1.png");
        BillAttachment a2 = attachment(2L, 10L, 100L, "/attachment/202609/10/u2.png");
        when(billAttachmentMapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(
                Arrays.asList(a1, a2));
        when(billAttachmentMapper.delete(any(LambdaQueryWrapperX.class))).thenReturn(2);
        Path f1 = writeFile("202609/10/u1.png", new byte[]{1});
        Path f2 = writeFile("202609/10/u2.png", new byte[]{2});

        service.deleteByBillId(100L);

        verify(billAttachmentMapper).delete(any(LambdaQueryWrapperX.class));
        assertFalse(Files.exists(f1), "级联删除后文件应被删除");
        assertFalse(Files.exists(f2), "级联删除后文件应被删除");
    }

    @Test
    void deleteAttachment_afterCommit_deletesFileOnlyAfterCommit() {
        // 事务提交后才物理删文件（afterCommit 语义）：
        // 注册同步回调后文件仍存在，仅提交（afterCommit）后文件被删；回滚则不删。
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/202609/10/u3.png");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        Path file = writeFile("202609/10/u3.png", new byte[]{9});
        when(billAttachmentMapper.deleteById(1L)).thenReturn(1);

        // 模拟活动事务：初始化事务同步 + 标记事务处于活跃
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.deleteAttachment(1L);
            verify(billAttachmentMapper).deleteById(1L);
            // 注册回调后（未提交）文件必须仍然存在——避免 DB 回滚而文件先没了
            assertTrue(Files.exists(file), "事务提交前不得物理删文件");

            // 触发 afterCommit（模拟事务提交成功）
            org.springframework.transaction.support.TransactionSynchronizationUtils.triggerAfterCommit();
            assertFalse(Files.exists(file), "事务提交后才物理删文件");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void deleteAttachment_afterRollback_fileKept() {
        // 事务回滚（未触发 afterCommit）：文件必须保留，保证 DB 与磁盘一致
        BillAttachment a = attachment(1L, 10L, 100L, "/attachment/202609/10/u4.png");
        when(billAttachmentMapper.selectById(1L)).thenReturn(a);
        Path file = writeFile("202609/10/u4.png", new byte[]{9});
        when(billAttachmentMapper.deleteById(1L)).thenReturn(1);

        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            service.deleteAttachment(1L);
            // 回滚：不触发 afterCommit
            assertTrue(Files.exists(file), "事务回滚后文件应保留（与 DB 一致）");
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
