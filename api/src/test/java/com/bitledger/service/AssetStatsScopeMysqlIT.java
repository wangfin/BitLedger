package com.bitledger.service;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.bo.StatsQueryBO;
import com.bitledger.pojo.bo.StatsScopeBO;
import com.bitledger.pojo.bo.WalletScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.CalendarMonthScopeVO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.pojo.vo.StatsScopeCategoryVO;
import com.bitledger.pojo.vo.StatsScopeTagVO;
import com.bitledger.pojo.vo.StatsScopeVO;
import com.bitledger.pojo.vo.StatsSummaryVO;
import com.bitledger.pojo.vo.WalletAssetScopeVO;
import com.bitledger.pojo.vo.WalletAssetSummaryVO;
import com.bitledger.service.impl.StatsServiceImpl;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import com.bitledgerit.AssetStatsScopeMysqlItConfig;
import com.bitledgerit.PausingMapperProxy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多账本资产/统计范围真实 MySQL 集成测试（默认 127.0.0.1:3317 / 合成库 bitledger_asset_stats_scope_it）。
 * <p>覆盖 owner/启停/币种/同名钱包/同名分类标签、区间分母、显式空、0/大页、
 * 同一响应一致快照、代表性多账本多月份规模与索引计划；不连接生产。
 */
@EnabledIfSystemProperty(named = "bitledger.it.mysql", matches = "true",
        disabledReason = "需显式 -Dbitledger.it.mysql=true 并启动专用回环 MySQL（默认端口 3317）")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = AssetStatsScopeMysqlItConfig.class)
class AssetStatsScopeMysqlIT {

    private static final String SCHEMA = "bitledger_asset_stats_scope_it";
    private static final String DEFAULT_HOST = "127.0.0.1";
    private static final int DEFAULT_PORT = 3317;

    private static final long USER_ID = 960_001L;
    private static final long OTHER_USER_ID = 960_002L;
    private static final long EMPTY_USER_ID = 960_003L;

    private static final long LEDGER_A = 960_010L;
    private static final long LEDGER_B = 960_011L;
    private static final long LEDGER_C_DISABLED = 960_012L;
    private static final long LEDGER_D_OTHER = 960_013L;

    private static final long WALLET_A1 = 960_020L;
    private static final long WALLET_A2 = 960_021L;
    private static final long WALLET_B1 = 960_022L;
    private static final long WALLET_B_USD = 960_023L;
    private static final long WALLET_C = 960_024L;
    private static final long WALLET_D = 960_025L;

    private static final long CAT_EXPENSE_PRESET = 960_030L;
    private static final long CAT_INCOME_PRESET = 960_031L;
    private static final long CAT_EXPENSE_A = 960_032L;
    private static final long CAT_EXPENSE_B = 960_033L;

    private static final long TAG_A = 960_040L;
    private static final long TAG_B = 960_041L;
    private static final long TAG_A2 = 960_042L;

    @Autowired
    private WalletService walletService;

    @Autowired
    private StatsService statsService;

    @Autowired
    private BillService billService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void requireOptInAndPrepareDedicatedSchema() throws Exception {
        String host = host();
        if (!"127.0.0.1".equals(host) && !"::1".equals(host)) {
            throw new IllegalStateException("bitledger.it.mysql.host 必须是回环字面量 127.0.0.1 或 ::1，实际: " + host);
        }
        int port = port();
        if (port <= 0 || port == 3306) {
            throw new IllegalStateException("必须使用专用端口（不能是默认 3306），实际: " + port);
        }
        try (Connection connection = DriverManager.getConnection(serverUrl(host, port), user(), password());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS `" + SCHEMA
                    + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }
        try (Connection connection = DriverManager.getConnection(schemaUrl(host, port), user(), password());
             Statement statement = connection.createStatement()) {
            if (!SCHEMA.equals(connection.getCatalog())) {
                throw new IllegalStateException("连接库不是专用合成库: " + connection.getCatalog());
            }
            for (String ddl : schemaStatements()) {
                statement.execute(ddl);
            }
        }
    }

    @BeforeEach
    void setUp() {
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "asset_stats_it"));
        PausingMapperProxy.disarm();
        jdbcTemplate.update("DELETE FROM bill_tag");
        jdbcTemplate.update("DELETE FROM tag");
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM category");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM ledger");
        resetBase();
    }

    @AfterEach
    void tearDown() {
        PausingMapperProxy.release();
        PausingMapperProxy.disarm();
        LoginUserContext.clear();
    }

    @Test
    void assetScopeGroupsByLedgerKeepsSameNameAndMixedCurrencyUnavailable() {
        WalletAssetScopeVO all = walletService.getAssetScope(scope("ALL", null));
        assertEquals(Arrays.asList(String.valueOf(LEDGER_A), String.valueOf(LEDGER_B)), all.getLedgerIds());
        assertEquals(2, all.getLedgers().size());
        WalletAssetScopeVO.LedgerItem a = all.getLedgers().get(0);
        assertTrue(a.getAmountsAvailable());
        assertEquals("CNY", a.getCurrency());
        assertEquals(0, new BigDecimal("150.00").compareTo(a.getTotalAsset()));
        assertEquals(2, a.getGroups().get(0).getWallets().size());
        assertEquals("现金", a.getGroups().get(0).getWallets().get(0).getName());
        assertEquals("现金", a.getGroups().get(0).getWallets().get(1).getName());
        assertEquals("960020", a.getGroups().get(0).getWallets().get(0).getId());
        assertEquals("960021", a.getGroups().get(0).getWallets().get(1).getId());

        WalletAssetScopeVO.LedgerItem b = all.getLedgers().get(1);
        assertFalse(b.getAmountsAvailable());
        assertNull(b.getCurrency());
        assertEquals(Arrays.asList("CNY", "USD"), b.getCurrencies());
        assertNull(b.getTotalAsset());
        assertNull(b.getGroups().get(0).getSubtotal());
        assertEquals("CNY", b.getGroups().get(0).getWallets().get(0).getCurrency());
        assertEquals("USD", b.getGroups().get(0).getWallets().get(1).getCurrency());

        // 旧单账本资产接口仍只算 A，响应形状不变
        WalletAssetSummaryVO oldA = walletService.getAssetSummary(LEDGER_A);
        assertEquals(0, new BigDecimal("150.00").compareTo(oldA.getTotalAsset()));
        assertEquals(2, oldA.getGroups().get(0).getWallets().size());

        // 停用/非本人自选整组拒绝；空用户真空态
        ServiceException invalid = assertThrows(ServiceException.class, () -> walletService.getAssetScope(
                scope("SELECTED", Arrays.asList(String.valueOf(LEDGER_A), String.valueOf(LEDGER_C_DISABLED)))));
        assertEquals(ErrorCodeConstants.LEDGER_SCOPE_INVALID.getCode(), invalid.getCode());

        LoginUserContext.set(new LoginUserContext.LoginUser(EMPTY_USER_ID, "empty"));
        WalletAssetScopeVO empty = walletService.getAssetScope(scope("ALL", null));
        assertTrue(empty.getLedgerIds().isEmpty());
        assertTrue(empty.getLedgers().isEmpty());
    }

    @Test
    void statsScopeWholePageUsesActualDenominatorAndIdentityGrouping() {
        insertStatsBills();
        StatsScopeVO page = statsService.getStatsScope(scopeBO("ALL", null,
                "2026-12-01 00:00:00", "2027-01-01 00:00:00", "day"));
        assertTrue(page.getAmountsAvailable());
        assertEquals(31, page.getDays());
        assertEquals(0, new BigDecimal("45.00").compareTo(page.getSummary().getTotalExpense()));
        assertEquals(0, new BigDecimal("30.00").compareTo(page.getSummary().getTotalIncome()));
        assertEquals(0, new BigDecimal("-15.00").compareTo(page.getSummary().getBalance()));
        assertEquals(0, new BigDecimal("1.45").compareTo(page.getDailyAverage().getAvgExpense()));
        assertEquals(0, new BigDecimal("0.97").compareTo(page.getDailyAverage().getAvgIncome()));

        // 预置分类同 ID 跨账本合并 16；自建同名分类仍按真实 ID 分开
        assertEquals(0, new BigDecimal("16.00").compareTo(category(page.getCategoryExpense(), CAT_EXPENSE_PRESET).getTotalAmount()));
        assertEquals(0, new BigDecimal("0.3556").compareTo(category(page.getCategoryExpense(), CAT_EXPENSE_PRESET).getRatio()));
        assertEquals(0, new BigDecimal("5.00").compareTo(category(page.getCategoryExpense(), CAT_EXPENSE_A).getTotalAmount()));
        assertEquals(0, new BigDecimal("20.00").compareTo(category(page.getCategoryExpense(), CAT_EXPENSE_B).getTotalAmount()));
        assertEquals(0, new BigDecimal("4.00").compareTo(category(page.getCategoryExpense(), 999_999L).getTotalAmount()));
        assertEquals(0, new BigDecimal("30.00").compareTo(category(page.getCategoryIncome(), CAT_INCOME_PRESET).getTotalAmount()));
        assertEquals(0, new BigDecimal("1.0000").compareTo(category(page.getCategoryIncome(), CAT_INCOME_PRESET).getRatio()));

        // 同名标签按真实 ID 分开；存在未打标签账单，比例分母仍是选集实际总额 45
        assertEquals(0, new BigDecimal("10.00").compareTo(tag(page.getTagExpense(), TAG_A).getTotalAmount()));
        assertEquals(0, new BigDecimal("26.00").compareTo(tag(page.getTagExpense(), TAG_B).getTotalAmount()));
        assertEquals(0, new BigDecimal("5.00").compareTo(tag(page.getTagExpense(), TAG_A2).getTotalAmount()));
        assertEquals(0, new BigDecimal("0.2222").compareTo(tag(page.getTagExpense(), TAG_A).getRatio()));
        assertTrue(page.getTagIncome().isEmpty());
        assertEquals(3, page.getTagExpense().size());

        // 月粒度只返回一个周期
        StatsScopeVO month = statsService.getStatsScope(scopeBO("ALL", null,
                "2026-12-01 00:00:00", "2027-01-01 00:00:00", "month"));
        assertEquals(1, month.getTrend().size());
        assertEquals("2026-12", month.getTrend().get(0).getPeriod());
        assertEquals(0, new BigDecimal("45.00").compareTo(month.getTrend().get(0).getExpenseAmount()));

        // 固定自选 A 只统计 A
        StatsScopeVO onlyA = statsService.getStatsScope(scopeBO("SELECTED",
                Collections.singletonList(String.valueOf(LEDGER_A)),
                "2026-12-01 00:00:00", "2027-01-01 00:00:00", "day"));
        assertEquals(0, new BigDecimal("19.00").compareTo(onlyA.getSummary().getTotalExpense()));
        assertEquals(0, new BigDecimal("30.00").compareTo(onlyA.getSummary().getTotalIncome()));
        assertEquals(0, new BigDecimal("10.00").compareTo(category(onlyA.getCategoryExpense(), CAT_EXPENSE_PRESET).getTotalAmount()));
        assertEquals(0, new BigDecimal("10.00").compareTo(tag(onlyA.getTagExpense(), TAG_A).getTotalAmount()));
        assertEquals(0, new BigDecimal("5.00").compareTo(tag(onlyA.getTagExpense(), TAG_A2).getTotalAmount()));
        assertEquals(2, onlyA.getTagExpense().size());

        // 旧单账本统计接口仍只算 A，旧响应字段不变
        StatsQueryBO query = new StatsQueryBO();
        query.setLedgerId(LEDGER_A);
        query.setBillTimeStart(java.time.LocalDateTime.of(2026, 12, 1, 0, 0));
        query.setBillTimeEnd(java.time.LocalDateTime.of(2027, 1, 1, 0, 0));
        StatsSummaryVO old = statsService.getSummary(query);
        assertEquals(0, new BigDecimal("19.00").compareTo(old.getTotalExpense()));
        assertEquals(0, new BigDecimal("30.00").compareTo(old.getTotalIncome()));
    }

    @Test
    void statsScopeNonCnyUnavailableAndZeroLedgerVacuous() {
        insertStatsBills();
        insertBill(960_200L, LEDGER_B, WALLET_B_USD, CAT_EXPENSE_PRESET, 1, "20.00",
                "2026-12-07 10:00:00", "usd", 0, 0L, 1);
        StatsScopeVO mixed = statsService.getStatsScope(scopeBO("ALL", null,
                "2026-12-01 00:00:00", "2027-01-01 00:00:00", "day"));
        assertFalse(mixed.getAmountsAvailable());
        assertNull(mixed.getSummary());
        assertNull(mixed.getTrend());
        assertNull(mixed.getDailyAverage());
        assertNull(mixed.getCategoryExpense());
        assertNull(mixed.getCategoryIncome());
        assertNull(mixed.getTagExpense());
        assertNull(mixed.getTagIncome());
        assertEquals(31, mixed.getDays());

        LoginUserContext.set(new LoginUserContext.LoginUser(EMPTY_USER_ID, "empty"));
        StatsScopeVO empty = statsService.getStatsScope(scopeBO("ALL", null,
                "2026-12-01 00:00:00", "2027-01-01 00:00:00", "day"));
        assertTrue(empty.getAmountsAvailable());
        assertTrue(empty.getLedgerIds().isEmpty());
        assertEquals(0, BigDecimal.ZERO.compareTo(empty.getSummary().getTotalExpense()));
        assertTrue(empty.getTrend().isEmpty());
        assertTrue(empty.getCategoryExpense().isEmpty());
        assertTrue(empty.getTagExpense().isEmpty());
        assertEquals(31, empty.getDays());
    }

    @Test
    @Timeout(60)
    void dayPageZeroRejectedAndLargePageUsesLongOffset() {
        insertBill(960_300L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "10.00",
                "2026-12-05 10:00:00", "one", 0, 0L, 1);

        BillCalendarDayScopeBO zero = dayBO("ALL", null, "2026-12-05", 1, 0);
        ServiceException zeroError = assertThrows(ServiceException.class,
                () -> billService.getCalendarDayScope(zero));
        assertEquals(GlobalErrorCodeConstants.BAD_REQUEST.getCode(), zeroError.getCode());

        BillCalendarDayScopeBO large = dayBO("ALL", null, "2026-12-05", 21_474_837, 100);
        BillCalendarDayScopeVO largeResult = billService.getCalendarDayScope(large);
        assertEquals(1L, largeResult.getTotal());
        assertTrue(largeResult.getList().isEmpty());

        BillCalendarDayScopeBO none = dayBO("ALL", null, "2026-12-05", 1, -1);
        BillCalendarDayScopeVO noneResult = billService.getCalendarDayScope(none);
        assertEquals(1, noneResult.getList().size());
    }

    @Test
    @Timeout(60)
    void monthSnapshotKeepsAvailabilityAndSummaryConsistent() throws Exception {
        insertBill(960_301L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "10.00",
                "2026-12-05 10:00:00", "base", 0, 0L, 1);
        PausingMapperProxy.arm("selectScopeNonCnyCount");
        CalendarMonthScopeVO result = runInWorker(() -> statsService.getCalendarMonthScope(
                monthBO("ALL", null, "2026-12")));
        // runInWorker 内部在暂停点等待；这里由 runInWorker 的 hook 完成插入
        assertTrue(result.getAmountsAvailable());
        assertEquals(0, new BigDecimal("10.00").compareTo(result.getTotalExpense()));
        assertEquals(0, new BigDecimal("10.00").compareTo(day(result, "2026-12-05").getExpenseAmount()));
    }

    @Test
    @Timeout(60)
    void daySnapshotKeepsListAndSubtotalConsistent() throws Exception {
        insertBill(960_302L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "10.00",
                "2026-12-05 10:00:00", "base", 0, 0L, 1);
        PausingMapperProxy.arm("selectScopeDailyBillPage");
        BillCalendarDayScopeVO result = runInWorker(() -> billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 1, 50)));
        assertEquals(1L, result.getTotal());
        assertEquals(1, result.getList().size());
        assertEquals(0, new BigDecimal("10.00").compareTo(result.getDayExpense()));
    }

    @Test
    @Timeout(60)
    void statsSnapshotKeepsAvailabilityAndSummaryConsistent() throws Exception {
        insertBill(960_303L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "10.00",
                "2026-12-05 10:00:00", "base", 0, 0L, 1);
        PausingMapperProxy.arm("selectScopedNonCnyCount");
        StatsScopeVO result = runInWorker(() -> statsService.getStatsScope(scopeBO("ALL", null,
                "2026-12-01 00:00:00", "2027-01-01 00:00:00", "day")));
        assertTrue(result.getAmountsAvailable());
        assertEquals(0, new BigDecimal("10.00").compareTo(result.getSummary().getTotalExpense()));
        assertEquals(0, new BigDecimal("10.00").compareTo(result.getCategoryExpense().get(0).getTotalAmount()));
        assertTrue(result.getTagExpense().isEmpty());
    }

    @Test
    @Timeout(60)
    void representativeScaleUsesLedgerTimeIndex() {
        long base = 960_500_000L;
        int id = 0;
        for (int month = 0; month < 12; month++) {
            for (int i = 0; i < 200; i++) {
                long ledger = i % 2 == 0 ? LEDGER_A : LEDGER_B;
                long wallet = i % 2 == 0 ? WALLET_A1 : WALLET_B1;
                String time = String.format("2026-%02d-%02d %02d:00:00",
                        month + 1, 1 + (i % 28), i % 24);
                insertBill(base + (id++), ledger, wallet, CAT_EXPENSE_PRESET, 1, "1.00",
                        time, "bulk-" + id, 0, 0L, 1);
            }
        }
        jdbcTemplate.execute("ANALYZE TABLE bill");

        assertTimeout(Duration.ofSeconds(20), () -> {
            StatsScopeVO dec = statsService.getStatsScope(scopeBO("ALL", null,
                    "2026-12-01 00:00:00", "2027-01-01 00:00:00", "day"));
            assertEquals(0, new BigDecimal("200.00").compareTo(dec.getSummary().getTotalExpense()));
            assertTrue(dec.getAmountsAvailable());
        });

        List<Map<String, Object>> indexes = jdbcTemplate.queryForList("SHOW INDEX FROM bill");
        assertTrue(indexes.stream().anyMatch(row -> "idx_ledger_time".equals(row.get("Key_name"))));

        List<Map<String, Object>> plan = jdbcTemplate.queryForList(
                "EXPLAIN SELECT IFNULL(SUM(CASE WHEN b.type = 1 THEN b.amount ELSE 0 END), 0) AS totalExpense, "
                        + "IFNULL(SUM(CASE WHEN b.type = 2 THEN b.amount ELSE 0 END), 0) AS totalIncome "
                        + "FROM bill b JOIN ledger l ON l.id = b.ledger_id AND l.deleted = 0 AND l.user_id = ? "
                        + "WHERE b.deleted = 0 AND b.bill_time >= ? AND b.bill_time < ? "
                        + "AND b.exclude_from_stat = 0 AND b.ledger_id IN (?,?)",
                USER_ID, Timestamp.valueOf("2026-12-01 00:00:00"),
                Timestamp.valueOf("2027-01-01 00:00:00"), LEDGER_A, LEDGER_B);
        assertFalse(plan.isEmpty());
        assertTrue(plan.stream().anyMatch(row -> "idx_ledger_time".equals(row.get("key"))
                        && "range".equals(row.get("type"))),
                "统计范围查询应以 range 使用 idx_ledger_time: " + plan);
    }

    /**
     * 在 worker 线程设置登录态；暂停点到达后主线程插入并发写入，再释放，返回真实服务响应。
     */
    private <T> T runInWorker(Supplier<T> action) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<T> future = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "asset_stats_it"));
                try {
                    return action.get();
                } finally {
                    LoginUserContext.clear();
                }
            });
            assertTrue(PausingMapperProxy.awaitPaused(10), "应到达 mapper 暂停点");
            insertConcurrentBillForSnapshotTest();
            PausingMapperProxy.release();
            return future.get(30, TimeUnit.SECONDS);
        } finally {
            PausingMapperProxy.release();
            pool.shutdownNow();
        }
    }

    /**
     * 暂停点后的并发写入：USD 账单用于月/统计币种门；普通 CNY 账单用于日 list/聚合。
     */
    private void insertConcurrentBillForSnapshotTest() {
        if (PausingMapperProxy.awaitedMethod() != null
                && PausingMapperProxy.awaitedMethod().contains("NonCny")) {
            insertBill(960_400L, LEDGER_B, WALLET_B_USD, CAT_EXPENSE_PRESET, 1, "20.00",
                    "2026-12-05 12:00:00", "concurrent-usd", 0, 0L, 1);
        } else {
            insertBill(960_401L, LEDGER_B, WALLET_B1, CAT_EXPENSE_PRESET, 1, "20.00",
                    "2026-12-05 12:00:00", "concurrent-cny", 0, 0L, 1);
        }
    }

    private void resetBase() {
        insertLedger(LEDGER_A, USER_ID, "IT 日常", 1, 0);
        insertLedger(LEDGER_B, USER_ID, "IT 旅行", 2, 0);
        insertLedger(LEDGER_C_DISABLED, USER_ID, "IT 停用", 99, 1);
        insertLedger(LEDGER_D_OTHER, OTHER_USER_ID, "IT 他人", 1, 0);

        insertWallet(WALLET_A1, LEDGER_A, "现金", "100.00", "CNY");
        insertWallet(WALLET_A2, LEDGER_A, "现金", "50.00", "CNY");
        insertWallet(WALLET_B1, LEDGER_B, "现金", "20.00", "CNY");
        insertWallet(WALLET_B_USD, LEDGER_B, "美元", "10.00", "USD");
        insertWallet(WALLET_C, LEDGER_C_DISABLED, "停用", "999.00", "USD");
        insertWallet(WALLET_D, LEDGER_D_OTHER, "他人", "888.00", "CNY");

        insertCategory(CAT_EXPENSE_PRESET, 0L, "餐饮", "canyinmeishi", 1);
        insertCategory(CAT_INCOME_PRESET, 0L, "工资", "gongzi", 2);
        insertCategory(CAT_EXPENSE_A, LEDGER_A, "餐饮", "canyinmeishi", 1);
        insertCategory(CAT_EXPENSE_B, LEDGER_B, "餐饮", "canyinmeishi", 1);

        insertTag(TAG_A, LEDGER_A, "旅行");
        insertTag(TAG_B, LEDGER_B, "旅行");
        insertTag(TAG_A2, LEDGER_A, "餐饮");
    }

    private void insertStatsBills() {
        insertBill(960_101L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "10.00",
                "2026-12-05 10:00:00", "preset-a", 0, 0L, 1);
        insertBill(960_102L, LEDGER_B, WALLET_B1, CAT_EXPENSE_PRESET, 1, "6.00",
                "2026-12-05 11:00:00", "preset-b", 0, 0L, 1);
        insertBill(960_103L, LEDGER_A, WALLET_A1, CAT_EXPENSE_A, 1, "5.00",
                "2026-12-06 10:00:00", "private-a", 0, 0L, 1);
        insertBill(960_104L, LEDGER_B, WALLET_B1, CAT_EXPENSE_B, 1, "20.00",
                "2026-12-05 12:00:00", "private-b", 0, 0L, 1);
        insertBill(960_105L, LEDGER_A, WALLET_A1, 999_999L, 1, "4.00",
                "2026-12-05 13:00:00", "missing-category", 0, 0L, 1);
        insertBill(960_106L, LEDGER_A, WALLET_A1, CAT_INCOME_PRESET, 2, "30.00",
                "2026-12-02 09:00:00", "income", 0, 0L, 1);
        insertBill(960_107L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "7.00",
                "2026-12-05 14:00:00", "excluded", 1, 0L, 1);
        insertBill(960_108L, LEDGER_A, WALLET_A1, 0L, 3, "50.00",
                "2026-12-05 15:00:00", "transfer", 0, WALLET_A2, 1);
        insertBill(960_109L, LEDGER_C_DISABLED, WALLET_C, CAT_EXPENSE_PRESET, 1, "100.00",
                "2026-12-05 16:00:00", "disabled", 0, 0L, 1);
        insertBill(960_110L, LEDGER_D_OTHER, WALLET_D, CAT_EXPENSE_PRESET, 1, "200.00",
                "2026-12-05 17:00:00", "other", 0, 0L, 1);
        insertBill(960_111L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "1.00",
                "2026-11-30 23:59:59", "before", 0, 0L, 1);
        insertBill(960_112L, LEDGER_A, WALLET_A1, CAT_EXPENSE_PRESET, 1, "1.00",
                "2027-01-01 00:00:00", "after", 0, 0L, 1);

        insertBillTag(LEDGER_A, 960_101L, TAG_A);
        insertBillTag(LEDGER_B, 960_102L, TAG_B);
        insertBillTag(LEDGER_A, 960_103L, TAG_A2);
        insertBillTag(LEDGER_B, 960_104L, TAG_B);
    }

    private void insertLedger(long id, long userId, String name, int sort, int status) {
        jdbcTemplate.update("INSERT INTO ledger(id,user_id,name,remark,sort,status) VALUES(?,?,?,?,?,?)",
                id, userId, name, "", sort, status);
    }

    private void insertWallet(long id, long ledgerId, String name, String balance, String currency) {
        jdbcTemplate.update("INSERT INTO wallet(id,ledger_id,name,balance,currency,type,`group`,status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                id, ledgerId, name, new BigDecimal(balance), currency, 11, 1, 0);
    }

    private void insertCategory(long id, long ledgerId, String name, String icon, int type) {
        jdbcTemplate.update("INSERT INTO category(id,ledger_id,parent_id,name,type,icon,sort,status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                id, ledgerId, 0L, name, type, icon, 0, 0);
    }

    private void insertTag(long id, long ledgerId, String name) {
        jdbcTemplate.update("INSERT INTO tag(id,ledger_id,name) VALUES(?,?,?)", id, ledgerId, name);
    }

    private void insertBill(long id, long ledgerId, long walletId, long categoryId, int type,
                            String amount, String billTime, String remark,
                            int excludeFromStat, long fromWalletId, int sourceType) {
        jdbcTemplate.update("INSERT INTO bill(id,ledger_id,wallet_id,from_wallet_id,category_id,type,amount,"
                        + "bill_time,remark,exclude_from_stat,exclude_from_budget,source_type) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, walletId, fromWalletId, categoryId, type, new BigDecimal(amount),
                Timestamp.valueOf(billTime), remark, excludeFromStat, 0, sourceType);
    }

    private void insertBillTag(long ledgerId, long billId, long tagId) {
        jdbcTemplate.update("INSERT INTO bill_tag(ledger_id,bill_id,tag_id) VALUES(?,?,?)",
                ledgerId, billId, tagId);
    }

    private WalletScopeBO scope(String scope, List<String> ids) {
        WalletScopeBO bo = new WalletScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        return bo;
    }

    private StatsScopeBO scopeBO(String scope, List<String> ids, String start, String end, String granularity) {
        StatsScopeBO bo = new StatsScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        bo.setBillTimeStart(start);
        bo.setBillTimeEnd(end);
        bo.setGranularity(granularity);
        return bo;
    }

    private StatsCalendarScopeBO monthBO(String scope, List<String> ids, String month) {
        StatsCalendarScopeBO bo = new StatsCalendarScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        bo.setMonth(month);
        return bo;
    }

    private BillCalendarDayScopeBO dayBO(String scope, List<String> ids, String date, int pageNo, int pageSize) {
        BillCalendarDayScopeBO bo = new BillCalendarDayScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ids);
        bo.setDate(date);
        bo.setPageNo(pageNo);
        bo.setPageSize(pageSize);
        return bo;
    }

    private static StatsScopeCategoryVO category(List<StatsScopeCategoryVO> list, long id) {
        return list.stream().filter(item -> String.valueOf(id).equals(item.getCategoryId()))
                .findFirst().orElseThrow();
    }

    private static StatsScopeTagVO tag(List<StatsScopeTagVO> list, long id) {
        return list.stream().filter(item -> String.valueOf(id).equals(item.getTagId()))
                .findFirst().orElseThrow();
    }

    private static CalendarMonthVO.DayItem day(CalendarMonthScopeVO vo, String date) {
        return vo.getDays().stream().filter(item -> date.equals(item.getDate())).findFirst().orElseThrow();
    }

    private static String host() {
        return System.getProperty("bitledger.it.mysql.host", DEFAULT_HOST);
    }

    private static int port() {
        return Integer.parseInt(System.getProperty("bitledger.it.mysql.port", String.valueOf(DEFAULT_PORT)));
    }

    private static String user() {
        return System.getProperty("bitledger.it.mysql.user", "root");
    }

    private static String password() {
        return System.getProperty("bitledger.it.mysql.password", "");
    }

    private static String commonParams() {
        return "?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true";
    }

    private static String serverUrl(String host, int port) {
        return "jdbc:mysql://" + host + ":" + port + "/" + commonParams();
    }

    private static String schemaUrl(String host, int port) {
        return "jdbc:mysql://" + host + ":" + port + "/" + SCHEMA + commonParams();
    }

    private static List<String> schemaStatements() throws IOException {
        String sql = new String(new ClassPathResource("mysql/asset_stats_scope_it_schema.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return Arrays.stream(sql.split(";"))
                .map(String::trim)
                .filter(statement -> !statement.isEmpty())
                .toList();
    }
}
