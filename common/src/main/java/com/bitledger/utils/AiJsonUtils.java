package com.bitledger.utils;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;

/**
 * AI 结构化返回的 Markdown code fence 清洗工具
 * <p>DeepSeek 等模型有时把结构化返回包进 ```json ... ``` 或 ``` ... ``` Markdown 代码块。
 * 所有结构化 JSON 解析入口统一在此清洗，避免各 Service 重复实现；
 * 清洗只针对以 ``` 开头的代码块包裹，普通月报等纯文本返回不会被误伤。
 * <p>同时提供 AI 响应安全元数据（日志隐私收敛）方法：所有解析/失败日志一律只输出
 * 响应长度 + 不可逆摘要，绝不输出响应正文/用户文本/账单备注等敏感内容。
 */
public class AiJsonUtils {

    private AiJsonUtils() {
    }

    /**
     * 去除 AI 返回文本最外层 ```json ``` / ``` ``` Markdown code fence 包裹，
     * 还原出纯净 JSON 字符串。
     * <p>仅当整段以 ``` 代码块包围（trim 后以三个反引号开头且存在配对反引号）才剥离，
     * 同时剥离可选的 json / JSON 语言标记；其余文本（普通月报、纯 JSON）原样返回。
     *
     * @param aiResponse AI 原始返回
     * @return 清洗后的 JSON 字符串（可为空串）
     */
    public static String stripMarkdownFence(String aiResponse) {
        if (StrUtil.isBlank(aiResponse)) {
            return StrUtil.blankToDefault(aiResponse, "");
        }
        String trimmed = aiResponse.trim();
        if (!trimmed.startsWith("```")) {
            return aiResponse;
        }
        // 定位代码块结束反引号（从头部 ``` 之后查找最后一个 ```）
        int closeIndex = trimmed.lastIndexOf("```");
        if (closeIndex <= 0) {
            return aiResponse;
        }
        String body = trimmed.substring(0, closeIndex).trim();
        // 去掉开头的 ```[lang]，只保留语言标记后的正文
        int firstNewline = body.indexOf('\n');
        if (firstNewline < 0) {
            // 单行代码块没有正文，返回空
            return "";
        }
        String head = body.substring(0, firstNewline).trim();
        if (!head.startsWith("```")) {
            return aiResponse;
        }
        return body.substring(firstNewline + 1).trim();
    }

    /**
     * 生成 AI 响应日志安全元数据（日志隐私收敛统一入口）：
     * 只含响应长度 + 不可逆 SHA-256 摘要，绝不输出响应正文，避免账单备注/OCR 内容等敏感文本进日志。
     * <p>日志用法统一：{@code resp={}} 只传本方法结果，不再传 {@code StrUtil.trim(aiResponse)}。
     *
     * @param aiResponse AI 原始返回（可能为 null）
     * @return 安全元数据字符串，如 {@code len=123 sha256=abc...}
     */
    public static String safeRespMetadata(String aiResponse) {
        int len = aiResponse == null ? 0 : aiResponse.length();
        String digest = aiResponse == null ? "" : DigestUtil.sha256Hex(aiResponse);
        return "len=" + len + " sha256=" + digest;
    }

}
