package com.bitledgerit;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 测试专用 Mapper 代理：在指定 mapper 方法返回后暂停，供并发写入在同一 Spring 只读事务内
 * 验证前后查询是否使用同一数据库快照；未 arm 时完全透传。
 */
public final class PausingMapperProxy {

    private static volatile String pauseMethod;
    private static volatile CountDownLatch paused;
    private static volatile CountDownLatch resume;

    private PausingMapperProxy() {
    }

    public static void arm(String methodName) {
        pauseMethod = methodName;
        paused = new CountDownLatch(1);
        resume = new CountDownLatch(1);
    }

    public static boolean awaitPaused(long seconds) throws InterruptedException {
        CountDownLatch latch = paused;
        return latch != null && latch.await(seconds, TimeUnit.SECONDS);
    }

    public static String awaitedMethod() {
        return pauseMethod;
    }

    public static void release() {
        CountDownLatch latch = resume;
        if (latch != null) {
            latch.countDown();
        }
    }

    public static void disarm() {
        pauseMethod = null;
        paused = null;
        resume = null;
    }

    @SuppressWarnings("unchecked")
    public static <T> T wrap(Class<T> type, T real) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> {
                    Object result;
                    try {
                        result = method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                    String target = pauseMethod;
                    if (target != null && target.equals(method.getName())) {
                        CountDownLatch pausedLatch = paused;
                        CountDownLatch resumeLatch = resume;
                        if (pausedLatch != null) {
                            pausedLatch.countDown();
                        }
                        if (resumeLatch != null && !resumeLatch.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("pausing mapper await timeout: " + target);
                        }
                    }
                    return result;
                });
    }
}
