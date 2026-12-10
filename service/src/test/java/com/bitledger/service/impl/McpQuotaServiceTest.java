package com.bitledger.service.impl;

import com.bitledger.config.McpProperties;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MCP 配额/限流单元测试
 * <p>覆盖：窗口请求限流（达上限拒绝）、窗口切换重置（同 Token）、累计返回行数配额（超限拒绝且不累计）、
 * 行数上限防溢出、24h 日窗口重置、有界 map（容量满 fail-closed 拒绝新 Token，不驱逐未过期条目、旧 Token
 * 读取计数保留）、并发容量原子不超限、26h 过期清理后接纳新 Token / 同 Token 重新接纳、null token fail-closed。
 * 进程内短协调锁 + 普通 Map，不连库。
 */
class McpQuotaServiceTest {

    private McpProperties props(int rate, long dailyRows, int maxEntries) {
        McpProperties p = new McpProperties();
        p.setEnabled(true);
        p.setEndpointPath("/mcp");
        p.setRequestRatePerMinute(rate);
        p.setMaxDailyRows(dailyRows);
        p.setQuotaMaxEntries(maxEntries);
        p.setMaxListItems(500);
        p.setMaxPageNo(100);
        return p;
    }

    @Test
    void rateLimit_allowsUpToMax_thenRejects() {
        McpQuotaService q = new McpQuotaService(props(3, 100, 100));
        assertTrue(q.tryAcquireRequest(1L)); // 1
        assertTrue(q.tryAcquireRequest(1L)); // 2
        assertTrue(q.tryAcquireRequest(1L)); // 3
        assertFalse(q.tryAcquireRequest(1L)); // 4 > 3
    }

    @Test
    void rateLimit_windowSwitchesAndResets_sameToken() throws Exception {
        McpQuotaService q = new McpQuotaService(props(2, 100, 100));
        assertTrue(q.tryAcquireRequest(1L));
        assertTrue(q.tryAcquireRequest(1L));
        assertFalse(q.tryAcquireRequest(1L)); // 窗口内第 3 次拒绝
        // 模拟窗口过期：把该 Token 条目 windowStart 拨回 61 秒前，下一次 acquire 应同锁切换窗口并清零计数放行
        Object entry = quotaEntry(q, 1L);
        Field windowStart = entry.getClass().getDeclaredField("windowStart");
        windowStart.setAccessible(true);
        windowStart.setLong(entry, System.currentTimeMillis() - 61_000L);
        assertTrue(q.tryAcquireRequest(1L)); // 新窗口放行
        assertTrue(q.tryAcquireRequest(1L)); // 新窗口第 2 次
        assertFalse(q.tryAcquireRequest(1L)); // 新窗口第 3 次拒绝
    }

    @Test
    void rowsQuota_accumulatesAndRejectsWhenOver() {
        McpQuotaService q = new McpQuotaService(props(100, 10, 100));
        assertTrue(q.tryAddRows(1L, 4));
        assertTrue(q.tryAddRows(1L, 4));
        assertFalse(q.tryAddRows(1L, 4)); // 8 + 4 > 10，拒绝且不累计
        assertTrue(q.tryAddRows(1L, 2)); // 累计 8，+2=10 放行
    }

    @Test
    void rowsQuota_ignoresNonPositive() {
        McpQuotaService q = new McpQuotaService(props(100, 10, 100));
        assertTrue(q.tryAddRows(1L, 0));
        assertTrue(q.tryAddRows(1L, -1));
    }

    @Test
    void rowsQuota_rejectsWithoutOverflow_onHugeRows() {
        McpQuotaService q = new McpQuotaService(props(100, 10, 100));
        assertTrue(q.tryAddRows(1L, 10));
        // 超大 rows：用 maxDailyRows - rows 判超限，不加后回滚，不发生溢出
        assertFalse(q.tryAddRows(1L, Long.MAX_VALUE));
        assertFalse(q.tryAddRows(2L, Long.MAX_VALUE)); // 新 Token 首次即超限拒绝
        assertFalse(q.tryAddRows(2L, 11));
    }

    @Test
    void dailyRowsQuota_resetsAfter24hWindow() throws Exception {
        McpQuotaService q = new McpQuotaService(props(100, 10, 100));
        assertTrue(q.tryAddRows(1L, 10)); // 10/10，满额
        assertFalse(q.tryAddRows(1L, 1)); // 超限拒绝
        // 模拟 24h 日窗口过期：把该 Token 条目 dayWindowStart 拨回 25 小时前
        Object entry = quotaEntry(q, 1L);
        Field dayWindowStart = entry.getClass().getDeclaredField("dayWindowStart");
        dayWindowStart.setAccessible(true);
        dayWindowStart.setLong(entry, System.currentTimeMillis() - 25L * 3600 * 1000L);
        // 日窗口重置后：行数配额恢复，可继续累计到新窗口上限
        assertTrue(q.tryAddRows(1L, 5));
        assertTrue(q.tryAddRows(1L, 5));
        assertFalse(q.tryAddRows(1L, 1)); // 新窗口 10/10 又满
    }

    @Test
    void boundedMap_rejectsNewTokenAtCapacity_keepsOld() throws Exception {
        McpQuotaService q = new McpQuotaService(props(100, 100, 2));
        q.tryAcquireRequest(1L);
        q.tryAcquireRequest(2L);
        assertFalse(q.tryAcquireRequest(3L)); // 容量满：新 Token 被拒（fail-closed），不驱逐未过期条目
        @SuppressWarnings("unchecked")
        Map<Long, ?> quotas = (Map<Long, ?>) field(q, "quotas").get(q);
        assertEquals(2, quotas.size(), "配额表必须保持容量上限内（防无界 map）");
        assertTrue(quotas.containsKey(1L), "容量超限后不得驱逐未过期条目");
        assertTrue(quotas.containsKey(2L), "容量超限后不得驱逐未过期条目");
        assertFalse(quotas.containsKey(3L), "容量满时应拒绝新 Token（fail-closed），不得插入");
    }

    @Test
    void boundedMap_oldTokenKeepsQuota_whenFull() throws Exception {
        McpQuotaService q = new McpQuotaService(props(100, 100, 2));
        assertTrue(q.tryAcquireRequest(1L));
        assertTrue(q.tryAcquireRequest(2L));
        // 容量满：新 Token 的请求限流与行数计量两条路径均被 fail-closed 拒绝
        assertFalse(q.tryAcquireRequest(3L));
        assertFalse(q.tryAddRows(3L, 1));
        // 已存在 Token 读取计数保留：请求仍放行、行数继续累计（不受容量满影响）
        assertTrue(q.tryAcquireRequest(1L));
        assertTrue(q.tryAddRows(1L, 5));
        assertTrue(q.tryAddRows(2L, 3));
        @SuppressWarnings("unchecked")
        Map<Long, ?> quotas = (Map<Long, ?>) field(q, "quotas").get(q);
        assertEquals(2, quotas.size());
        assertTrue(quotas.containsKey(1L));
        assertTrue(quotas.containsKey(2L));
        assertFalse(quotas.containsKey(3L));
    }

    @Test
    void boundedMap_concurrentNewTokens_neverExceedCapacity() throws Exception {
        int maxEntries = 4;
        int threads = 64;
        McpQuotaService q = new McpQuotaService(props(100, 100, maxEntries));
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        java.util.List<Thread> workers = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            long tid = 10_000L + i;
            Thread t = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (q.tryAcquireRequest(tid)) {
                    accepted.incrementAndGet();
                }
            });
            workers.add(t);
            t.start();
        }
        start.countDown();
        for (Thread t : workers) {
            t.join();
        }
        @SuppressWarnings("unchecked")
        Map<Long, ?> quotas = (Map<Long, ?>) field(q, "quotas").get(q);
        assertEquals(maxEntries, quotas.size(), "并发插入后条目数不得超过容量上限");
        assertEquals(quotas.size(), accepted.get(), "被接纳 Token 数必须等于表内条目数（并发容量原子不超限）");
    }

    @Test
    void boundedMap_acceptsNewTokenAfterExpiredCleanup() throws Exception {
        McpQuotaService q = new McpQuotaService(props(100, 100, 2));
        assertTrue(q.tryAcquireRequest(1L));
        assertTrue(q.tryAcquireRequest(2L));
        assertFalse(q.tryAcquireRequest(3L)); // 容量满：拒绝
        // 模拟 Token 1 超过 26h 无访问（废弃条目，可清理回收）
        Object entry = quotaEntry(q, 1L);
        Field lastAccess = entry.getClass().getDeclaredField("lastAccess");
        lastAccess.setAccessible(true);
        lastAccess.setLong(entry, System.currentTimeMillis() - 27L * 3600 * 1000L);
        // 过期清理后：新 Token 3L 被接纳，1L 被清理，2L（活跃）保留
        assertTrue(q.tryAcquireRequest(3L));
        @SuppressWarnings("unchecked")
        Map<Long, ?> quotas = (Map<Long, ?>) field(q, "quotas").get(q);
        assertFalse(quotas.containsKey(1L), "超过 26h 无访问的过期条目应被清理");
        assertTrue(quotas.containsKey(2L), "未过期的活跃条目应保留");
        assertTrue(quotas.containsKey(3L), "过期清理后新 Token 应被接纳");
        assertEquals(2, quotas.size());
    }

    @Test
    void boundedMap_sameTokenReAdmittedAfterCleanup() throws Exception {
        McpQuotaService q = new McpQuotaService(props(100, 10, 2));
        assertTrue(q.tryAcquireRequest(1L));
        assertTrue(q.tryAcquireRequest(2L));
        assertTrue(q.tryAddRows(1L, 10)); // Token 1 行数满额
        assertFalse(q.tryAddRows(1L, 1)); // 超限拒绝
        // 模拟 Token 1 超过 26h 无访问（废弃条目）
        Object entry = quotaEntry(q, 1L);
        Field lastAccess = entry.getClass().getDeclaredField("lastAccess");
        lastAccess.setAccessible(true);
        lastAccess.setLong(entry, System.currentTimeMillis() - 27L * 3600 * 1000L);
        // 同一 Token 1 再次访问：其过期条目被清理回收后重新建条目，重新接纳、行数计数重置
        assertTrue(q.tryAcquireRequest(1L));
        assertTrue(q.tryAddRows(1L, 5));
        @SuppressWarnings("unchecked")
        Map<Long, ?> quotas = (Map<Long, ?>) field(q, "quotas").get(q);
        assertEquals(2, quotas.size());
        assertTrue(quotas.containsKey(1L));
        assertTrue(quotas.containsKey(2L));
    }

    @Test
    void nullToken_failsClosed() {
        McpQuotaService q = new McpQuotaService(props(3, 100, 100));
        assertFalse(q.tryAcquireRequest(null));
        assertFalse(q.tryAddRows(null, 1));
    }

    private static Object quotaEntry(McpQuotaService q, Long tokenId) throws Exception {
        @SuppressWarnings("unchecked")
        Map<Long, Object> quotas = (Map<Long, Object>) field(q, "quotas").get(q);
        return quotas.get(tokenId);
    }

    private static Field field(Object target, String name) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

}
