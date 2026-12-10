package com.bitledger.service.impl;

import com.bitledger.config.McpProperties;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * MCP 只读配额/限流（进程内、原子、单实例适用）
 * <p>覆盖原批准要求：Token 维度窗口原子限流 + 每日累计返回行数配额。
 * <ul>
 *   <li><b>短协调锁（短临界区）</b>：配额表全部状态操作在单把短 {@code synchronized} 协调锁内串行执行
 *       （过期清理 / 条目创建 / 窗口切换与计数 / 行数计量），锁内仅内存操作、不调用 DB/网络；
 *       表为小容量普通 {@code HashMap}（默认上限 512），用表实际 {@code size()} 作容量事实，
 *       无 CAS、无原子字段、无 putIfAbsent 回滚竞态。</li>
 *   <li><b>请求限流</b>：每 Token 固定窗口（默认 60s）内请求数上限；窗口过期则同锁内重置起始时间并清零计数，
 *       切换与计数原子，不丢并发请求；对每个 HTTP 请求（含初始化/工具调用/通知）计费，
 *       GET 在 stateless 传输下被拒绝但仍计费，无法绕过计量。</li>
 *   <li><b>每日行数配额（24h 固定窗口）</b>：每 Token 按 24h 固定窗口累计返回行数，窗口过期即重置
 *       （真实日重置，非永不重置）；超限拒绝后续读取，用 {@code maxDailyRows - rows} 判超限防溢出，
 *       不做加后回滚。</li>
 *   <li><b>有界内存 + 容量满 fail-closed</b>：容量满先清理超过 {@code ENTRY_TTL_MS}（26h）无访问的过期条目，
 *       仍满则拒绝新 Token 计量（fail-closed，不驱逐未过期条目、不重置既有 Token 读取计数）。</li>
 *   <li><b>过期清理（26h）</b>：仅回收超过 26h 无访问的废弃条目（26h &gt; 24h 日窗口，活跃条目不因清理
 *       提前重置日计数）；清理与访问同锁，无竞态。</li>
 *   <li><b>边界</b>：tokenId 为 null 一律拒绝（fail-closed）。</li>
 *   <li><b>重启重置 / 多实例不共享</b>：进程内存状态，JVM 重启清零；多实例部署各自独立不共享配额（当前为单实例，文档已注明）。</li>
 * </ul>
 */
@Service
public class McpQuotaService {

    /**
     * 每 Token 配额状态（请求窗口 + 每日行数窗口 + 最近访问，普通字段，全部经协调锁访问）
     */
    private static final class QuotaEntry {
        /**
         * 请求限流窗口起始时间（毫秒时间戳）
         */
        long windowStart;

        /**
         * 当前窗口内请求计数
         */
        int requestCount;

        /**
         * 每日行数配额 24h 窗口起始时间（毫秒时间戳）
         */
        long dayWindowStart;

        /**
         * 当前 24h 窗口内累计返回行数
         */
        long rowCount;

        /**
         * 最近访问时间（毫秒时间戳，用于 26h 过期清理判断）
         */
        long lastAccess;
    }

    /**
     * 配额状态表（普通 HashMap，全部访问均在协调锁内；有界，见 maxEntries）
     */
    private final Map<Long, QuotaEntry> quotas = new HashMap<>();

    /**
     * 配额状态协调锁（短临界区：仅内存操作，锁内不调用 DB/网络）
     */
    private final Object lock = new Object();

    /**
     * 请求限流窗口时长（毫秒，固定 60s）
     */
    private static final long WINDOW_MS = 60_000L;

    /**
     * 每日行数配额窗口时长（毫秒，固定 24h；窗口过期即重置累计行数，真实日重置）
     */
    private static final long DAY_WINDOW_MS = 24L * 3600 * 1000L;

    /**
     * 条目过期时长（毫秒，超过该时长无访问则清理回收；26h &gt; 24h 日窗口 + 2h 安全窗，
     * 活跃条目不因清理提前重置日计数；仅用于回收废弃条目内存）
     */
    private static final long ENTRY_TTL_MS = 26L * 3600 * 1000L;

    /**
     * 每窗口最大请求数
     */
    private final int maxRequestsPerWindow;

    /**
     * 每 Token 24h 窗口累计返回行数上限
     */
    private final long maxDailyRows;

    /**
     * 配额表容量上限（防无界 map）
     */
    private final int maxEntries;

    public McpQuotaService(McpProperties mcpProperties) {
        this.maxRequestsPerWindow = mcpProperties.getRequestRatePerMinute();
        this.maxDailyRows = mcpProperties.getMaxDailyRows();
        this.maxEntries = mcpProperties.getQuotaMaxEntries();
    }

    /**
     * 请求限流：返回 false 表示本窗口请求数已超限，或配额表容量满（新 Token，fail-closed），或 tokenId 为 null。
     *
     * @param tokenId 授权记录编号
     * @return true 允许；false 超限 / 容量满拒绝新 Token / null token
     */
    public boolean tryAcquireRequest(Long tokenId) {
        if (tokenId == null) {
            // null Token fail-closed
            return false;
        }
        long now = System.currentTimeMillis();
        synchronized (lock) {
            QuotaEntry entry = entryOrReject(tokenId, now);
            if (entry == null) {
                // 配额表容量满：拒绝新 Token（fail-closed，不驱逐未过期条目）；已存在 Token 不受影响
                return false;
            }
            resetDailyIfElapsed(entry, now);
            // 固定窗口：窗口过期则同锁内重置起始时间并清零计数（切换与计数原子，不丢并发请求）
            if (entry.windowStart == 0 || now - entry.windowStart >= WINDOW_MS) {
                entry.windowStart = now;
                entry.requestCount = 0;
            }
            entry.requestCount++;
            entry.lastAccess = now;
            return entry.requestCount <= maxRequestsPerWindow;
        }
    }

    /**
     * 累计返回行数配额：返回 false 表示累计将超限（不累计，拒绝本次返回）、配额表容量满（新 Token，fail-closed）
     * 或 tokenId 为 null；非正行数不计费（返回 true，与既有语义一致）。
     *
     * @param tokenId 授权记录编号
     * @param rows    本次拟返回行数
     * @return true 允许；false 超限 / 容量满拒绝新 Token / null token
     */
    public boolean tryAddRows(Long tokenId, long rows) {
        if (tokenId == null) {
            // null Token fail-closed
            return false;
        }
        if (rows <= 0) {
            // 非正行数不计费（与既有语义一致）
            return true;
        }
        long now = System.currentTimeMillis();
        synchronized (lock) {
            QuotaEntry entry = entryOrReject(tokenId, now);
            if (entry == null) {
                // 配额表容量满：拒绝新 Token（fail-closed）；已存在 Token 不受影响
                return false;
            }
            resetDailyIfElapsed(entry, now);
            entry.lastAccess = now;
            if (entry.rowCount > maxDailyRows - rows) {
                // 将超限：用 maxDailyRows - rows 判超限防溢出，不加后回滚
                return false;
            }
            entry.rowCount += rows;
            return true;
        }
    }

    /**
     * 获取（或创建）指定 Token 的配额条目（须在协调锁内调用）。
     * <p>未过期已存在 Token 直接复用（读取计数保留，不受容量限制）；已过期（>26h 无访问）条目
     * 移除后按新 Token 重建（26h TTL 对既有条目统一生效）；新 Token 先清理过期条目腾容量，
     * 容量仍满则 fail-closed 返回 {@code null}（拒绝本次计量，不驱逐未过期条目）。
     *
     * @return 条目；容量满拒绝新 Token 时返回 {@code null}
     */
    private QuotaEntry entryOrReject(Long tokenId, long now) {
        QuotaEntry existing = quotas.get(tokenId);
        if (existing != null) {
            if (now - existing.lastAccess > ENTRY_TTL_MS) {
                // 已过期（>26h 无访问）条目不复用：移除后按新 Token 重新创建（彻底重置窗口/日计数），
                // 26h TTL 对既有条目统一生效（清理同 Token 场景）
                quotas.remove(tokenId);
            } else {
                return existing;
            }
        }
        // 容量将满/已满：先清理超过 26h 无访问的过期条目（活跃条目不清理）
        if (quotas.size() >= maxEntries) {
            cleanupExpired(now);
        }
        if (quotas.size() >= maxEntries) {
            return null;
        }
        QuotaEntry created = new QuotaEntry();
        created.dayWindowStart = now;
        created.lastAccess = now;
        quotas.put(tokenId, created);
        return created;
    }

    /**
     * 每日行数配额 24h 固定窗口：窗口过期则重置累计行数（真实日重置，须在协调锁内调用）。
     */
    private void resetDailyIfElapsed(QuotaEntry entry, long now) {
        if (entry.dayWindowStart == 0 || now - entry.dayWindowStart >= DAY_WINDOW_MS) {
            entry.dayWindowStart = now;
            entry.rowCount = 0;
        }
    }

    /**
     * 过期清理：仅移除超过 {@code ENTRY_TTL_MS}（26h）无访问的废弃条目（须在协调锁内调用）；
     * 不做 LRU 驱逐，容量满时由 {@link #entryOrReject} fail-closed 拒绝。
     */
    private void cleanupExpired(long now) {
        Iterator<Map.Entry<Long, QuotaEntry>> it = quotas.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, QuotaEntry> e = it.next();
            if (now - e.getValue().lastAccess > ENTRY_TTL_MS) {
                it.remove();
            }
        }
    }

}
