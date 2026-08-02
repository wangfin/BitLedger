package com.bitledger.utils;

import lombok.Getter;

/**
 * 业务逻辑异常
 */
@Getter
public class ServiceException extends RuntimeException {

    /**
     * 业务错误码
     */
    private final Integer code;

    public ServiceException(ErrorCode errorCode) {
        super(errorCode.getMsg());
        this.code = errorCode.getCode();
    }

    public ServiceException(Integer code, String message) {
        super(message);
        this.code = code;
    }

}
