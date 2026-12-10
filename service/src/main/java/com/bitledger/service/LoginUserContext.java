package com.bitledger.service;

/**
 * 当前登录用户上下文（ThreadLocal 保存，请求结束后由拦截器清理）
 */
public class LoginUserContext {

    /**
     * 私有构造方法，禁止实例化
     */
    private LoginUserContext() {
    }

    /**
     * 登录用户信息
     */
    public static class LoginUser {

        /**
         * 用户编号
         */
        private final Long userId;

        /**
         * 登录用户名
         */
        private final String username;

        /**
         * 普通登录会话编号（JWT 载荷 sid；旧无状态 token 为 null）
         */
        private final String sid;

        public LoginUser(Long userId, String username) {
            this(userId, username, null);
        }

        public LoginUser(Long userId, String username, String sid) {
            this.userId = userId;
            this.username = username;
            this.sid = sid;
        }

        public Long getUserId() {
            return userId;
        }

        public String getUsername() {
            return username;
        }

        public String getSid() {
            return sid;
        }
    }

    /**
     * ThreadLocal 保存当前线程的登录用户
     */
    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();

    /**
     * 设置当前登录用户
     *
     * @param loginUser 登录用户
     */
    public static void set(LoginUser loginUser) {
        HOLDER.set(loginUser);
    }

    /**
     * 获取当前登录用户
     *
     * @return 登录用户，未登录时返回 null
     */
    public static LoginUser get() {
        return HOLDER.get();
    }

    /**
     * 获取当前登录用户编号
     *
     * @return 用户编号，未登录时返回 null
     */
    public static Long getUserId() {
        LoginUser loginUser = HOLDER.get();
        return loginUser == null ? null : loginUser.getUserId();
    }

    /**
     * 获取当前登录用户名
     *
     * @return 用户名，未登录时返回 null
     */
    public static String getUsername() {
        LoginUser loginUser = HOLDER.get();
        return loginUser == null ? null : loginUser.getUsername();
    }

    /**
     * 清空当前线程的登录用户（防止线程复用导致的数据泄漏）
     */
    public static void clear() {
        HOLDER.remove();
    }

}