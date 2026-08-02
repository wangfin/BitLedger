package com.bitledger.utils;

/**
 * 全局错误码
 */
public class GlobalErrorCodeConstants {

    private GlobalErrorCodeConstants() {
    }

    public static final ErrorCode SUCCESS = new ErrorCode(0, "成功");

    // ========== 客户端错误段 ==========

    public static final ErrorCode BAD_REQUEST = new ErrorCode(400, "请求参数不正确");
    public static final ErrorCode UNAUTHORIZED = new ErrorCode(401, "账号未登录");
    public static final ErrorCode FORBIDDEN = new ErrorCode(403, "没有该操作权限");
    public static final ErrorCode NOT_FOUND = new ErrorCode(404, "请求地址不存在");
    public static final ErrorCode METHOD_NOT_ALLOWED = new ErrorCode(405, "请求方法不正确");

    // ========== 服务端错误段 ==========

    public static final ErrorCode INTERNAL_SERVER_ERROR = new ErrorCode(500, "系统异常");

}
