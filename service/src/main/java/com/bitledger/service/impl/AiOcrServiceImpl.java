package com.bitledger.service.impl;

import cn.hutool.core.io.FileUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.vo.AiOcrResultVO;
import com.bitledger.service.AiOcrService;
import com.bitledger.service.LedgerService;
import com.bitledger.utils.AiJsonUtils;
import com.bitledger.utils.ServiceException;
import com.bitledger.utils.ServiceExceptionUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * AI 截图识别 Service 实现
 */
@Service
@Slf4j
public class AiOcrServiceImpl implements AiOcrService {

    /**
     * 类型：支出
     */
    private static final int TYPE_EXPENSE = 1;

    /**
     * 类型：收入
     */
    private static final int TYPE_INCOME = 2;

    /**
     * 图片大小上限（5MB；Controller 先按 MultipartFile.getSize() 拦截，Service 对 byte[] 再做二次校验）
     */
    private static final long MAX_IMAGE_SIZE = 5L * 1024 * 1024;

    /**
     * 账单时间格式（AI 输出约定 yyyy-MM-dd HH:mm:ss）
     */
    private static final DateTimeFormatter BILL_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * system Prompt：约束 AI 只输出结构化 JSON 对象
     */
    private static final String SYSTEM_PROMPT = "你是支付截图识别助手。请识别图片中的支付信息，只输出一个 JSON 对象，不要其他文字、不要 Markdown 代码块。"
            + "字段：type（整数，1支出 2收入，无法判断则省略）、amount（数字，如 35.50，无法判断则省略）、"
            + "billTime（字符串 yyyy-MM-dd HH:mm:ss，无法判断则省略）、merchant（字符串，商户/交易对方名，无则空串）、"
            + "remark（字符串，备注，含商户名，无则空串）、categoryGuess（字符串，猜测的消费分类，如\"餐饮\"，无法判断则省略）。"
            + "识别不出或不确定的字段一律省略，绝不编造。";

    @Resource(name = "aiClassifyExecutor")
    private ThreadPoolTaskExecutor aiClassifyExecutor;

    @Resource
    private ChatModel chatModel;

    @Resource
    private LedgerService ledgerService;

    @Value("${bitledger.ai.enabled:false}")
    private boolean aiEnabled;

    @Value("${spring.ai.openai.api-key:}")
    private String deepseekApiKey;

    @Value("${bitledger.ai.timeout-ms:15000}")
    private long timeoutMs;

    @Value("${bitledger.ai.vision-model:deepseek-v4-flash-vision-exp}")
    private String visionModel;

    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public AiOcrResultVO recognize(Long ledgerId, byte[] imageBytes, String filename) {
        // 校验账本存在且归属当前用户
        ledgerService.validateLedgerOwner(ledgerId);
        // 校验 AI 识图功能启用且已配置密钥
        if (!aiEnabled) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_NOT_ENABLED);
        }
        if (StrUtil.isBlank(deepseekApiKey)) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_NOT_CONFIGURED);
        }
        // 图片校验：非空 + 大小（5MB 二次校验，在 AI 调用前拒绝）+ 格式支持（jpg/jpeg/png/webp）
        if (imageBytes == null || imageBytes.length == 0) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_IMAGE_EMPTY);
        }
        if (imageBytes.length > MAX_IMAGE_SIZE) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_IMAGE_TOO_LARGE);
        }
        MimeType mimeType = resolveImageMimeType(filename);
        if (mimeType == null) {
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_IMAGE_FORMAT_UNSUPPORTED);
        }
        // 调用 DeepSeek Vision 模型识别图片（Future.get 超时控制）
        String aiResponse = callAi(mimeType, imageBytes);
        // 解析返回 JSON 并组装 VO；识别失败不抛异常，走前端人工填写
        return parseResult(aiResponse);
    }

    /**
     * 根据文件名后缀推断图片 MIME 类型，仅支持 jpg/jpeg/png/webp，否则返回 null
     */
    private MimeType resolveImageMimeType(String filename) {
        if (StrUtil.isBlank(filename)) {
            return null;
        }
        String ext = StrUtil.emptyToDefault(FileUtil.extName(filename), "").toLowerCase();
        switch (ext) {
            case "jpg":
            case "jpeg":
                return MimeTypeUtils.IMAGE_JPEG;
            case "png":
                return MimeTypeUtils.IMAGE_PNG;
            case "webp":
                return MimeTypeUtils.parseMimeType("image/webp");
            default:
                return null;
        }
    }

    /**
     * 调用 DeepSeek Vision 模型并对返回施加超时控制
     * <p>线程池拒绝/超时/中断/调用异常均转为业务异常；超时/中断/调用异常时一律
     * {@code cancel(true)} 取消任务，中断时恢复线程中断标志；业务错误（ServiceException）不吞掉。
     */
    private String callAi(MimeType mimeType, byte[] imageBytes) {
        UserMessage userMessage = UserMessage.builder()
                .text(SYSTEM_PROMPT)
                .media(new Media(mimeType, new ByteArrayResource(imageBytes)))
                .build();
        Future<String> future;
        try {
            future = aiClassifyExecutor.submit(() -> {
                ChatResponse response = chatModel.call(new Prompt(userMessage,
                        OpenAiChatOptions.builder().model(visionModel).build()));
                return response.getResult().getOutput().getText();
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            log.warn("[aiOcr] AI 线程池已满被拒绝");
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_CALL_FAIL);
        }
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            future.cancel(true);
            log.warn("[aiOcr] AI 识图调用超时 timeout={}ms", timeoutMs);
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_CALL_FAIL);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_CALL_FAIL);
        } catch (java.util.concurrent.ExecutionException e) {
            future.cancel(true);
            log.warn("[aiOcr] AI 识图调用失败（超时/网络/非 2xx）", e);
            if (e.getCause() instanceof ServiceException) {
                throw (ServiceException) e.getCause();
            }
            throw ServiceExceptionUtil.exception(ErrorCodeConstants.AI_OCR_CALL_FAIL);
        }
    }

    /**
     * 解析 AI 返回的 JSON，提取记账预填字段；任何一步失败或返回为空均视为识别失败（success=false，不抛异常）
     */
    private AiOcrResultVO parseResult(String aiResponse) {
        AiOcrResultVO vo = new AiOcrResultVO();
        vo.setSuccess(false);
        if (StrUtil.isBlank(aiResponse)) {
            log.warn("[aiOcr] AI 返回为空");
            return vo;
        }
        JSONObject parsed;
        try {
            // 统一剥离 ```json ``` 等 Markdown code fence
            parsed = JSONUtil.parseObj(AiJsonUtils.stripMarkdownFence(aiResponse));
        } catch (Exception e) {
            log.warn("[aiOcr] AI 返回解析失败 resp={}", AiJsonUtils.safeRespMetadata(aiResponse), e);
            return vo;
        }
        // 逐字段安全提取，失败置 null，绝不抛异常
        vo.setType(parseType(parsed.getStr("type")));
        vo.setAmount(parseAmount(parsed.getStr("amount")));
        vo.setBillTime(parseBillTime(parsed.getStr("billTime")));
        vo.setMerchant(StrUtil.blankToDefault(parsed.getStr("merchant"), null));
        vo.setRemark(StrUtil.blankToDefault(parsed.getStr("remark"), null));
        vo.setCategoryGuess(StrUtil.blankToDefault(parsed.getStr("categoryGuess"), null));
        // 能解析出至少一个有效字段即视为识别成功
        vo.setSuccess(vo.getType() != null || vo.getAmount() != null || vo.getBillTime() != null
                || vo.getMerchant() != null || vo.getRemark() != null || vo.getCategoryGuess() != null);
        return vo;
    }

    /**
     * 解析 type 为 1 或 2，非法或空返回 null
     */
    private Integer parseType(String str) {
        try {
            if (StrUtil.isBlank(str)) {
                return null;
            }
            int v = Integer.parseInt(str.trim());
            if (v == TYPE_EXPENSE || v == TYPE_INCOME) {
                return v;
            }
            return null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析 amount 为 BigDecimal，非法或空返回 null
     */
    private BigDecimal parseAmount(String str) {
        try {
            if (StrUtil.isBlank(str)) {
                return null;
            }
            return new BigDecimal(str.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 解析 billTime 为 LocalDateTime（yyyy-MM-dd HH:mm:ss），非法或空返回 null
     */
    private LocalDateTime parseBillTime(String str) {
        try {
            if (StrUtil.isBlank(str)) {
                return null;
            }
            return LocalDateTime.parse(str.trim(), BILL_TIME_FORMAT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

}
