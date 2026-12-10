package com.bitledger.config;

import com.bitledger.service.McpAuthResult;

/**
 * MCP 请求级授权上下文（ThreadLocal，由 {@link McpAuthFilter} 在鉴权通过后写入，请求结束清理）
 * <p>工具执行从该上下文取已验证身份与授权边界（账本集合/作用域），绝不信任模型参数携带的身份。
 */
public class McpRequestContext {

    /**
     * 私有构造方法，禁止实例化
     */
    private McpRequestContext() {
    }

    /**
     * ThreadLocal 保存当前请求的授权信息
     */
    private static final ThreadLocal<McpAuthResult> HOLDER = new ThreadLocal<>();

    /**
     * 设置当前请求授权信息
     *
     * @param authResult 授权校验结果
     */
    public static void set(McpAuthResult authResult) {
        HOLDER.set(authResult);
    }

    /**
     * 获取当前请求授权信息
     *
     * @return 授权信息；未鉴权/无效时返回 null
     */
    public static McpAuthResult get() {
        return HOLDER.get();
    }

    /**
     * 清空当前线程授权信息（防止线程复用导致数据泄漏）
     */
    public static void clear() {
        HOLDER.remove();
    }

}
