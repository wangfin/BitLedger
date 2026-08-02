package com.bitledger.enums;

import com.bitledger.utils.ErrorCode;

/**
 * 业务错误码
 */
public class ErrorCodeConstants {

    private ErrorCodeConstants() {
    }

    // ========== 钱包模块 1-001-000-000 ==========
    public static final ErrorCode WALLET_NOT_EXISTS = new ErrorCode(1_001_000_001, "钱包不存在");
    public static final ErrorCode WALLET_NAME_EXISTS = new ErrorCode(1_001_000_002, "钱包名称已存在");

}
