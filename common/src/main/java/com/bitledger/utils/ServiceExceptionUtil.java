package com.bitledger.utils;

import cn.hutool.core.util.StrUtil;

/**
 * 服务异常工具类
 */
public class ServiceExceptionUtil {

    private ServiceExceptionUtil() {
    }

    public static ServiceException exception(ErrorCode errorCode) {
        return new ServiceException(errorCode);
    }

    public static ServiceException exception(ErrorCode errorCode, Object... params) {
        String message = StrUtil.format(errorCode.getMsg(), params);
        return new ServiceException(errorCode.getCode(), message);
    }

}
