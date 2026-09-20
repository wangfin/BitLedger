package com.bitledger.controller;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.BillAttachmentVO;
import com.bitledger.service.BillAttachmentService;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 账单附件 Controller 上传大小预检测试
 * <p>验证：超限附件在调用 getBytes() 前即被 getSize() 拦截（不把 5MB 以上文件读入内存），
 * Service 不被调用；合法附件正常透传。
 */
class BillAttachmentControllerTest {

    private BillAttachmentController controller;
    private BillAttachmentService billAttachmentService;

    @BeforeEach
    void setUp() {
        controller = new BillAttachmentController();
        billAttachmentService = mock(BillAttachmentService.class);
        inject(controller, "billAttachmentService", billAttachmentService);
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

    @Test
    void upload_overLimitSize_rejectedBeforeGetBytesAndService() throws Exception {
        // 超过 5MB 的 multipart：getSize() 拦截，抛业务错误
        MultipartFile file = mock(MultipartFile.class);
        when(file.getSize()).thenReturn(5L * 1024 * 1024 + 1);

        ServiceException e = assertThrows(ServiceException.class,
                () -> controller.upload(file, 100L));

        assertEquals(ErrorCodeConstants.ATTACHMENT_FILE_FORMAT_UNSUPPORTED.getCode(), e.getCode());
        // 关键：不得调用 getBytes()（不把大文件读进内存），也不得调用 Service
        verify(file, never()).getBytes();
        verify(billAttachmentService, never()).uploadAttachment(any(), any(), any());
    }

    @Test
    void upload_nullFile_rejectedBeforeAnyTouch() throws Exception {
        // null 文件：直接抛"附件文件为空"，不触碰 getSize/getBytes，不调用 Service
        ServiceException e = assertThrows(ServiceException.class,
                () -> controller.upload(null, 100L));

        assertEquals(ErrorCodeConstants.ATTACHMENT_FILE_EMPTY.getCode(), e.getCode());
        verify(billAttachmentService, never()).uploadAttachment(any(), any(), any());
    }

    @Test
    void upload_emptyFile_rejectedBeforeGetBytesAndService() throws Exception {
        // 空文件（isEmpty()=true）：读流前即抛"附件文件为空"，不得调用 getBytes/Service
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(true);

        ServiceException e = assertThrows(ServiceException.class,
                () -> controller.upload(file, 100L));

        assertEquals(ErrorCodeConstants.ATTACHMENT_FILE_EMPTY.getCode(), e.getCode());
        verify(file, never()).getSize();
        verify(file, never()).getBytes();
        verify(billAttachmentService, never()).uploadAttachment(any(), any(), any());
    }

    @Test
    void upload_exactly5MB_allowed() throws Exception {
        // 边界：恰好 5MB 允许（不拦截），正常透传 Service
        byte[] payload = new byte[5 * 1024 * 1024];
        MockMultipartFile file = new MockMultipartFile("file", "b.png", "image/png", payload);
        BillAttachmentVO vo = new BillAttachmentVO();
        vo.setId(8L);
        when(billAttachmentService.uploadAttachment(eq(payload), eq("b.png"), eq(100L))).thenReturn(vo);

        BillAttachmentVO result = controller.upload(file, 100L);

        assertEquals(8L, result.getId());
        verify(billAttachmentService).uploadAttachment(eq(payload), eq("b.png"), eq(100L));
    }

    @Test
    void upload_withinLimit_forwardsBytesAndName() throws Exception {
        // 合法附件（<=5MB）：正常读 bytes 透传 Service
        byte[] payload = new byte[]{1, 2, 3};
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", payload);
        BillAttachmentVO vo = new BillAttachmentVO();
        vo.setId(7L);
        when(billAttachmentService.uploadAttachment(eq(payload), eq("a.png"), eq(100L))).thenReturn(vo);

        BillAttachmentVO result = controller.upload(file, 100L);

        assertEquals(7L, result.getId());
        verify(billAttachmentService).uploadAttachment(eq(payload), eq("a.png"), eq(100L));
    }
}
