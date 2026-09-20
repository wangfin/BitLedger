package com.bitledger.config;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AI 配置启动期校验（fail-fast，profile 无关，所有环境一致）
 * <p>背景：spring-ai-starter 的 OpenAI 自动配置在创建 {@code ChatModel} bean 时会强制校验
 * {@code spring.ai.openai.api-key} 非空（{@code Assert.hasText}），该检查发生在业务
 * {@code bitledger.ai.enabled} 判断之前；一旦 key 解析为空，即使 AI 关闭也直接启动失败。
 * <p>方案：{@code spring.ai.openai.api-key} 在未注入 {@code AI_API_KEY} 时回退到明确非秘密的
 * sentinel 占位值 {@link #DISABLED_PLACEHOLDER}（可公开，不是真实 key 前缀），使 AI 关闭时
 * Spring bean 可正常构造但不外呼；此处再对「AI 已启用但 key 缺失/为空/仍为 sentinel」做启动期
 * fail-fast，杜绝以占位值外呼。
 * <p>安全：校验逻辑绝不打印/记录 api-key 的值。
 */
@Component
public class AiConfigurationValidator {

    /**
     * AI 关闭时的 api-key 占位 sentinel（非秘密，可公开；对应 application.yaml 中
     * {@code spring.ai.openai.api-key: ${AI_API_KEY:bitledger-ai-disabled-placeholder}}）
     */
    public static final String DISABLED_PLACEHOLDER = "bitledger-ai-disabled-placeholder";

    /**
     * AI 分类功能是否启用（环境变量 AI_ENABLED 覆盖，默认关闭）
     */
    @Value("${bitledger.ai.enabled:false}")
    private boolean aiEnabled;

    /**
     * OpenAI 兼容 API Key（解析结果；未注入 AI_API_KEY 时为 sentinel，不记录值）
     */
    @Value("${spring.ai.openai.api-key:}")
    private String apiKey;

    /**
     * AI 关闭（默认）时允许 sentinel/空，普通业务正常启动；
     * AI 启用时 api-key 必须为真实非空且非 sentinel 值，否则拒绝启动。
     */
    @PostConstruct
    public void validate() {
        if (!aiEnabled) {
            return;
        }
        if (apiKey == null || apiKey.isBlank() || DISABLED_PLACEHOLDER.equals(apiKey)) {
            throw new IllegalStateException(
                    "bitledger.ai.enabled=true 但未配置有效的 AI API Key（spring.ai.openai.api-key / 环境变量 AI_API_KEY），"
                            + "拒绝启动：请设置 AI_API_KEY 为真实的 DeepSeek API Key");
        }
    }

}
