package com.bitledger.config;

import com.bitledger.utils.CommonResult;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;

/**
 * 全局异常处理器
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    /**
     * 业务异常
     */
    @ExceptionHandler(value = ServiceException.class)
    public CommonResult<?> serviceExceptionHandler(ServiceException ex) {
        // 业务异常属预期内事件，打 warn 且只打单层堆栈，不全栈 error
        StackTraceElement[] stackTraces = ex.getStackTrace();
        if (stackTraces != null && stackTraces.length > 0) {
            log.warn("[serviceExceptionHandler] code({}) message({}) at {}", ex.getCode(), ex.getMessage(), stackTraces[0]);
        } else {
            log.warn("[serviceExceptionHandler] code({}) message({})", ex.getCode(), ex.getMessage());
        }
        return CommonResult.error(ex.getCode(), ex.getMessage());
    }

    /**
     * 处理请求参数校验失败
     */
    @ExceptionHandler(value = {BindException.class, MethodArgumentNotValidException.class})
    public CommonResult<?> bindExceptionHandler(BindException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String message = fieldError == null ? null : fieldError.getDefaultMessage();
        return CommonResult.error(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), message);
    }

    /**
     * 处理单个参数校验失败
     */
    @ExceptionHandler(value = {ConstraintViolationException.class})
    public CommonResult<?> constraintViolationExceptionHandler(ConstraintViolationException ex) {
        ConstraintViolation<?> violation = ex.getConstraintViolations().stream().findFirst().orElse(null);
        String message = violation == null ? null : violation.getMessage();
        return CommonResult.error(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), message);
    }

    /**
     * 处理请求参数缺失
     *
     * 例如：接口设置了 {@code @RequestParam("xx")} 参数，但请求未传递 xx 参数
     */
    @ExceptionHandler(value = MissingServletRequestParameterException.class)
    public CommonResult<?> missingServletRequestParameterExceptionHandler(MissingServletRequestParameterException ex) {
        String message = String.format("请求参数不正确:缺少参数%s", ex.getParameterName());
        return CommonResult.error(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), message);
    }

    /**
     * 处理请求参数类型不匹配
     *
     * 例如：接口设置了 {@code @RequestParam} 参数类型为 Integer，请求传递的类型为 String
     */
    @ExceptionHandler(value = MethodArgumentTypeMismatchException.class)
    public CommonResult<?> methodArgumentTypeMismatchExceptionHandler(MethodArgumentTypeMismatchException ex) {
        // 参数类型不匹配时使用中文提示并携带参数名，避免把 Spring 内部英文原文抛给前端
        String message = String.format("请求参数类型不匹配:%s", ex.getName());
        return CommonResult.error(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), message);
    }

    /**
     * 处理请求体不可读
     *
     * 例如：请求体为空、JSON 格式错误或类型转换失败
     */
    @ExceptionHandler(value = HttpMessageNotReadableException.class)
    public CommonResult<?> httpMessageNotReadableExceptionHandler(HttpMessageNotReadableException ex) {
        // 请求体缺失 / JSON 格式错误 / 类型转换失败，Spring 内部 message 为英文异常原文，不可直接抛给前端
        return CommonResult.error(GlobalErrorCodeConstants.BAD_REQUEST);
    }

    /**
     * 处理请求地址不存在
     */
    @ExceptionHandler(value = {NoHandlerFoundException.class, NoResourceFoundException.class})
    public CommonResult<?> noHandlerFoundExceptionHandler(Exception ex) {
        log.debug("[noHandlerFoundExceptionHandler]", ex);
        return CommonResult.error(GlobalErrorCodeConstants.NOT_FOUND);
    }

    /**
     * 处理请求方法不正确
     */
    @ExceptionHandler(value = HttpRequestMethodNotSupportedException.class)
    public CommonResult<?> httpRequestMethodNotSupportedExceptionHandler(HttpRequestMethodNotSupportedException ex) {
        return CommonResult.error(GlobalErrorCodeConstants.METHOD_NOT_ALLOWED);
    }

    /**
     * 处理数据库访问异常，返回友好文案，避免 SQL 报错原文泄漏给前端
     */
    @ExceptionHandler(value = DataAccessException.class)
    public CommonResult<?> dataAccessExceptionHandler(DataAccessException ex) {
        log.error("[dataAccessExceptionHandler]", ex);
        return CommonResult.error(GlobalErrorCodeConstants.INTERNAL_SERVER_ERROR.getCode(), "系统繁忙，请稍后重试");
    }

    /**
     * 处理系统异常，兜底
     */
    @ExceptionHandler(value = Exception.class)
    public CommonResult<?> defaultExceptionHandler(Throwable ex) {
        // 先拆包外层包装异常，避免吞掉业务语义
        if (ex.getCause() instanceof ServiceException) {
            // 业务异常按 warn + 单层堆栈返回
            return serviceExceptionHandler((ServiceException) ex.getCause());
        }
        log.error("[defaultExceptionHandler]", ex);
        return CommonResult.error(GlobalErrorCodeConstants.INTERNAL_SERVER_ERROR);
    }

    }
