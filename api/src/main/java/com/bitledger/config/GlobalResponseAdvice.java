package com.bitledger.config;

import com.bitledger.utils.CommonResult;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * 统一响应包装切面：Controller 直接返回裸对象，此处统一包成 CommonResult
 * <p>跳过：标注 @NoWrap 的方法（文件导出裸响应）、返回类型已是 CommonResult 的（防御）
 */
@RestControllerAdvice(basePackages = "com.bitledger.controller")
public class GlobalResponseAdvice implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        // 标注 @NoWrap 的跳过（文件导出已写裸响应）
        if (returnType.getMethodAnnotation(NoWrap.class) != null) {
            return false;
        }
        // 返回类型已是 CommonResult 的跳过（防二次包装）
        if (CommonResult.class.isAssignableFrom(returnType.getParameterType())) {
            return false;
        }
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        // 防御：body 已是 CommonResult 则原样返回
        if (body instanceof CommonResult) {
            return body;
        }
        return CommonResult.success(body);
    }
}
