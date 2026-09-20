package com.bitledger.service.impl;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * AI 识图上传大小限制回归测试（非备份上传限额补丁）
 * <p>超限图片必须在解析/AI 调用前拒绝（5MB）：recognize 对 byte[] 做二次校验，
 * 且不触发 AI 调用（线程池不提交）。
 */
class AiOcrServiceImplTest {

    private ChatModel chatModel;

    private static void inject(Object target, String field, Object value) {
        try {
            java.lang.reflect.Field f = target.getClass().getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private AiOcrServiceImpl newService() {
        AiOcrServiceImpl service = new AiOcrServiceImpl();
        chatModel = Mockito.mock(ChatModel.class);
        inject(service, "aiClassifyExecutor", Mockito.mock(org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor.class));
        inject(service, "chatModel", chatModel);
        inject(service, "ledgerService", Mockito.mock(com.bitledger.service.LedgerService.class));
        // 启用 AI 并注入密钥，让流程走到图片校验段（大小/空校验在配置校验之后、AI 调用之前）
        inject(service, "aiEnabled", true);
        inject(service, "deepseekApiKey", "sk-test");
        return service;
    }

    @Test
    void recognize_imageOver5MB_rejectedBeforeAiCall() {
        // 5MB 上限：超过则抛 AI_OCR_IMAGE_TOO_LARGE，且不调用 AI（线程池不提交、chatModel 不触达）
        byte[] tooLarge = new byte[5 * 1024 * 1024 + 1];
        AiOcrServiceImpl service = newService();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.recognize(10L, tooLarge, "a.png"));
        assertEquals(ErrorCodeConstants.AI_OCR_IMAGE_TOO_LARGE.getCode(), e.getCode());
        // 大小超限在 AI 调用前拒绝：chatModel 不得被触达（按 Prompt 重载校验）
        Mockito.verify(chatModel, Mockito.never()).call(Mockito.any(org.springframework.ai.chat.prompt.Prompt.class));
    }

    @Test
    void recognize_imageEmpty_stillRejected() {
        // 保持既有空校验：空图片仍抛 AI_OCR_IMAGE_EMPTY
        AiOcrServiceImpl service = newService();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.recognize(10L, new byte[0], "a.png"));
        assertEquals(ErrorCodeConstants.AI_OCR_IMAGE_EMPTY.getCode(), e.getCode());
    }

    @Test
    void recognize_imageSizeLimitExact_notRejectedBySize() {
        // 恰好 5MB（边界内）：大小校验不误伤——因文件名格式非法（非 jpg/png/webp）走到格式校验，
        // 证明未被大小拦截
        AiOcrServiceImpl service = newService();
        byte[] exact = new byte[5 * 1024 * 1024];
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.recognize(10L, exact, "a.gif"));
        assertEquals(ErrorCodeConstants.AI_OCR_IMAGE_FORMAT_UNSUPPORTED.getCode(), e.getCode());
    }
}
