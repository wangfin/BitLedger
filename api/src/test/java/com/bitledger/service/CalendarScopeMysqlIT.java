package com.bitledger.service;

import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.pojo.bo.BillCalendarDayScopeBO;
import com.bitledger.pojo.bo.BillPageBO;
import com.bitledger.pojo.bo.BillPageScopeBO;
import com.bitledger.pojo.bo.StatsCalendarScopeBO;
import com.bitledger.pojo.vo.BillCalendarDayScopeVO;
import com.bitledger.pojo.vo.BillDailyGroupVO;
import com.bitledger.pojo.vo.BillScopeDailyItemVO;
import com.bitledger.pojo.vo.BillPageScopeItemVO;
import com.bitledger.pojo.vo.BillPageScopeVO;
import com.bitledger.pojo.vo.CalendarMonthScopeVO;
import com.bitledger.pojo.vo.CalendarMonthVO;
import com.bitledger.utils.ServiceException;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多账本日历范围真实 MySQL 集成测试（默认 127.0.0.1:3317 / 合成库 bitledger_calendar_scope_it）。
 * <p>仅在显式 {@code -Dbitledger.it.mysql=true} 且提供专用回环实例时运行；默认 surefire 不匹配 *IT，不会触库。
 * 使用实际 Service 事务代理、真实 MyBatis-Plus Mapper 与合成库，覆盖：
 * owner/停用/空/别名、月临界、跨账本排除、全天全局分页与同秒 ID、混合币种/未知币种、
 * 旧单账本行为不变，以及代表性数据规模下的索引计划与往返。
 * <p>不启动完整 Spring Boot（无 Redis/AI/凭据/Web 容器），也不访问任何既有业务库。
 */
@EnabledIfSystemProperty(named = "bitledger.it.mysql", matches = "true",
        disabledReason = "需显式 -Dbitledger.it.mysql=true 并启动专用回环 MySQL（默认端口 3317）")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = com.bitledgerit.CalendarScopeMysqlItConfig.class)
class CalendarScopeMysqlIT {

    /** 专用合成库名，固定且不与业务库共用。 */
    private static final String SCHEMA = "bitledger_calendar_scope_it";
    /** 缺省只接受显式回环字面量。 */
    private static final String DEFAULT_HOST = "127.0.0.1";
    /** 项目既有合成测试实例端口（非默认 3306）。 */
    private static final int DEFAULT_PORT = 3317;

    private static final long USER_ID = 920_001L;
    private static final long OTHER_USER_ID = 920_002L;
    private static final long EMPTY_USER_ID = 920_003L;

    private static final long LEDGER_A = 2092527587194163240L;
    private static final long LEDGER_B = 2092527587194163241L;
    private static final long LEDGER_C_DISABLED = 2092527587194163242L;
    private static final long LEDGER_D_OTHER = 2092527587194163243L;

    private static final long WALLET_A_CNY = 2092527587194163300L;
    private static final long WALLET_B_CNY = 2092527587194163301L;
    private static final long WALLET_B_USD = 2092527587194163302L;
    private static final long WALLET_C = 2092527587194163303L;
    private static final long WALLET_D = 2092527587194163304L;

    private static final long CAT_EXPENSE = 2092527587194163400L;
    private static final long CAT_INCOME = 2092527587194163401L;

    private static final long BILL_A1 = 2092527587194164001L;
    private static final long BILL_A2 = 2092527587194164002L;
    private static final long BILL_B1 = 2092527587194164003L;
    private static final long BILL_B2 = 2092527587194164004L;
    private static final long BILL_C1 = 2092527587194164005L;
    private static final long BILL_D1 = 2092527587194164006L;

    @Autowired
    private StatsService statsService;

    @Autowired
    private BillService billService;

    @Autowired
    private LedgerService ledgerService;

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
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "calendar_scope_it"));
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
        LoginUserContext.clear();
    }

    @Test
    void allAndSelectedScopeResolveOwnerEnabledLedgersAndKeepAliases() {
        insertCoreBills();

        CalendarMonthScopeVO all = statsService.getCalendarMonthScope(monthBO("ALL", null));
        // 只包含本人启用 A/B（sort 升序），停用 C 与他人 D 均排除
        assertEquals(Arrays.asList(str(LEDGER_A), str(LEDGER_B)), all.getLedgerIds());
        assertEquals(2, all.getLedgers().size());
        assertEquals("IT 日常", all.getLedgers().get(0).getName());
        assertEquals("IT 旅行", all.getLedgers().get(1).getName());
        assertTrue(all.getAmountsAvailable());
        assertAmount("31.00", all.getTotalExpense());
        assertAmount("5.00", all.getTotalIncome());
        assertAmount("-26.00", all.getBalance());
        assertAmount("30.00", day(all, "2026-12-05").getExpenseAmount());
        assertAmount("1.00", day(all, "2026-12-01").getExpenseAmount());

        // 固定自选保持 SELECTED，即便恰好等于启用全集也不会自动变 ALL
        CalendarMonthScopeVO selected = statsService.getCalendarMonthScope(
                monthBO("SELECTED", List.of(str(LEDGER_B), str(LEDGER_A))));
        assertEquals("SELECTED", selected.getScope());
        assertEquals(Arrays.asList(str(LEDGER_B), str(LEDGER_A)), selected.getLedgerIds());
        assertAmount("31.00", selected.getTotalExpense());

        BillCalendarDayScopeVO dayAll = billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 1, 50));
        assertEquals(2L, dayAll.getTotal());
        assertAmount("30.00", dayAll.getDayExpense());
        assertAmount("0.00", dayAll.getDayIncome());
        assertEquals(Arrays.asList(str(BILL_B1), str(BILL_A1)),
                Arrays.asList(dayAll.getList().get(0).getId(), dayAll.getList().get(1).getId()));
        assertEquals("IT 旅行", dayAll.getList().get(0).getLedgerName());
        assertEquals("CNY", dayAll.getList().get(0).getWalletCurrency());
        assertEquals("IT 日常", dayAll.getList().get(1).getLedgerName());

        // 自选缺省/停用/不存在/非本人/重复/非法/ALL 携带自选，全部同一业务码
        assertScopeInvalid(monthBO("SELECTED", Collections.emptyList()));
        assertScopeInvalid(monthBO("SELECTED", List.of(str(LEDGER_A), str(LEDGER_C_DISABLED))));
        assertScopeInvalid(monthBO("SELECTED", List.of(str(LEDGER_A), "2092527587194163999")));
        assertScopeInvalid(monthBO("SELECTED", List.of(str(LEDGER_A), str(LEDGER_D_OTHER))));
        assertScopeInvalid(monthBO("SELECTED", List.of(str(LEDGER_A), str(LEDGER_A))));
        assertScopeInvalid(monthBO("SELECTED", List.of("abc")));
        assertScopeInvalid(monthBO("ALL", List.of(str(LEDGER_A))));

        // 零账本真空态：不 fallback、不报错、金额为 0、日期仍补全
        LoginUserContext.set(new LoginUserContext.LoginUser(EMPTY_USER_ID, "empty_user"));
        CalendarMonthScopeVO empty = statsService.getCalendarMonthScope(monthBO("ALL", null));
        assertTrue(empty.getLedgerIds().isEmpty());
        assertTrue(empty.getLedgers().isEmpty());
        assertTrue(empty.getAmountsAvailable());
        assertAmount("0.00", empty.getTotalExpense());
        assertEquals(31, empty.getDays().size());
        BillCalendarDayScopeVO emptyDay = billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 1, 50));
        assertEquals(0L, emptyDay.getTotal());
        assertTrue(emptyDay.getList().isEmpty());
        assertAmount("0.00", emptyDay.getDayExpense());
    }

    @Test
    void monthAndDayRangesAreLeftClosedRightOpen() {
        // 仅 A；11-30 23:59:59 与 2027-01-01 00:00:00 不计入 2026-12
        insertBill(BILL_A1, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "1.00",
                "2026-11-30 23:59:59", "before-month");
        insertBill(BILL_A2, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "2.00",
                "2026-12-01 00:00:00", "month-first");
        insertBill(BILL_B1, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "3.00",
                "2026-12-31 23:59:59", "month-last");
        insertBill(BILL_C1, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "4.00",
                "2027-01-01 00:00:00", "next-month");

        CalendarMonthScopeVO month = statsService.getCalendarMonthScope(
                monthBO("SELECTED", List.of(str(LEDGER_A))));
        assertAmount("5.00", month.getTotalExpense());
        assertAmount("2.00", day(month, "2026-12-01").getExpenseAmount());
        assertAmount("3.00", day(month, "2026-12-31").getExpenseAmount());

        BillCalendarDayScopeVO firstDay = billService.getCalendarDayScope(
                dayBO("SELECTED", List.of(str(LEDGER_A)), "2026-12-01", 1, 50));
        assertEquals(1L, firstDay.getTotal());
        assertAmount("2.00", firstDay.getDayExpense());
        BillCalendarDayScopeVO lastDay = billService.getCalendarDayScope(
                dayBO("SELECTED", List.of(str(LEDGER_A)), "2026-12-31", 1, 50));
        assertEquals(1L, lastDay.getTotal());
        assertAmount("3.00", lastDay.getDayExpense());
    }

    @Test
    void scopedBillPageUsesOwnerAndExclusiveEndWithStableGlobalCursor() {
        long base = 2092527587195100000L;
        for (int i = 1; i <= 6; i++) {
            long ledger = i % 2 == 0 ? LEDGER_A : LEDGER_B;
            long wallet = i % 2 == 0 ? WALLET_A_CNY : WALLET_B_CNY;
            insertBill(base + i, ledger, wallet, CAT_EXPENSE, 2, "1.00",
                    "2026-12-31 23:59:59", "scope-cursor-" + i);
        }
        insertBill(base + 7, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 2, "2.00",
                "2027-01-01 00:00:00", "scope-end-exclusive");
        insertBill(base + 8, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 2, "3.00",
                "2026-11-30 23:59:59", "scope-no-lower-bound");
        long scopeTag = 2092527587194163501L;
        insertTag(scopeTag, LEDGER_A, "范围标签");
        insertBillTag(2092527587194163502L, LEDGER_A, base + 2, scopeTag);

        List<String> seen = new ArrayList<>();
        BillPageScopeBO next = scopePage("SELECTED", List.of(str(LEDGER_A), str(LEDGER_B)),
                "2027-01-01 00:00:00", 2);
        int pages = 0;
        while (true) {
            BillPageScopeVO page = billService.getBillPageScope(next);
            pages++;
            assertEquals(2, page.getLedgerIds().size());
            if (pages == 1) {
                assertFalse(page.getWallets().isEmpty());
                assertFalse(page.getCategories().isEmpty());
            } else {
                assertTrue(page.getWallets().isEmpty());
                assertTrue(page.getCategories().isEmpty());
            }
            for (BillPageScopeItemVO item : page.getList()) {
                assertTrue(item.getLedgerId().equals(str(LEDGER_A)) || item.getLedgerId().equals(str(LEDGER_B)));
                seen.add(item.getId());
            }
            if (!page.getHasMore()) {
                assertNull(page.getNextCursor());
                break;
            }
            assertNotNull(page.getNextCursor());
            next = scopePage("SELECTED", List.of(str(LEDGER_A), str(LEDGER_B)),
                    "2027-01-01 00:00:00", 2);
            next.setCursor(page.getNextCursor());
            assertTrue(pages < 10, "cursor page must make progress");
        }
        List<String> expected = List.of(str(base + 6), str(base + 5), str(base + 4), str(base + 3),
                str(base + 2), str(base + 1), str(base + 8));
        assertEquals(expected, seen);
        assertEquals((long) seen.size(), seen.stream().distinct().count());
        BillPageScopeVO taggedPage = billService.getBillPageScope(scopePage(
                "SELECTED", List.of(str(LEDGER_A)), "2027-01-01 00:00:00", 10));
        BillPageScopeItemVO tagged = taggedPage.getList().stream()
                .filter(item -> str(base + 2).equals(item.getId())).findFirst().orElseThrow();
        assertEquals(str(scopeTag), tagged.getTags().get(0).getId());
        assertEquals(str(LEDGER_A), tagged.getTags().get(0).getLedgerId());

        // 仅本人启用账本可读；停用、他人、非法范围都统一业务码。
        assertBillScopeInvalid(scopePage("SELECTED", List.of(str(LEDGER_A), str(LEDGER_C_DISABLED)), null, 10));
        assertBillScopeInvalid(scopePage("SELECTED", List.of(str(LEDGER_A), str(LEDGER_D_OTHER)), null, 10));
        assertBillScopeInvalid(scopePage("SELECTED", List.of("not-a-ledger"), null, 10));

        // 筛选 ID 不在选定范围时明确拒绝，不悄悄放宽到另一账本。
        BillPageScopeBO badWallet = scopePage("SELECTED", List.of(str(LEDGER_A)), null, 10);
        badWallet.setWalletId(str(WALLET_B_CNY));
        ServiceException walletError = assertThrows(ServiceException.class,
                () -> billService.getBillPageScope(badWallet));
        assertEquals(ErrorCodeConstants.BILL_SCOPE_FILTER_INVALID.getCode(), walletError.getCode());
        long privateCategoryB = 2092527587194163499L;
        insertCategory(privateCategoryB, LEDGER_B, "B 私有分类", "other", 2);
        BillPageScopeBO badCategory = scopePage("SELECTED", List.of(str(LEDGER_A)), null, 10);
        badCategory.setCategoryId(str(privateCategoryB));
        ServiceException categoryError = assertThrows(ServiceException.class,
                () -> billService.getBillPageScope(badCategory));
        assertEquals(ErrorCodeConstants.BILL_SCOPE_FILTER_INVALID.getCode(), categoryError.getCode());

        LoginUserContext.set(new LoginUserContext.LoginUser(EMPTY_USER_ID, "empty_user"));
        BillPageScopeVO empty = billService.getBillPageScope(scopePage("ALL", null, null, 10));
        assertTrue(empty.getLedgerIds().isEmpty());
        assertTrue(empty.getList().isEmpty());
        assertTrue(empty.getWallets().isEmpty());
        assertTrue(empty.getCategories().isEmpty());
    }

    @Test
    void scopedBillPageKeepsArchivedWalletOptionsAndCategoryParentIdsWithoutChangingOldPage() {
        long mappedLedger = WechatWalletMergeMapping.DAILY_LEDGER_ID;
        long archivedWallet = WechatWalletMergeMapping.DAILY_SOURCE_WALLET_ID;
        long targetWallet = WechatWalletMergeMapping.DAILY_TARGET_WALLET_ID;
        long ordinaryDisabledWallet = 2092527587194163990L;
        long parentCategory = 2092527587194163490L;
        long childCategory = parentCategory + 1;
        insertLedger(mappedLedger, USER_ID, "映射账本", 3, 0);
        insertWallet(archivedWallet, mappedLedger, "微信", "CNY");
        insertWallet(targetWallet, mappedLedger, "微信", "CNY");
        insertWallet(ordinaryDisabledWallet, mappedLedger, "微信", "CNY");
        jdbcTemplate.update("UPDATE wallet SET status=1 WHERE id IN (?,?)", archivedWallet, ordinaryDisabledWallet);
        jdbcTemplate.update("INSERT INTO category(id,ledger_id,parent_id,name,type,icon,sort,status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                parentCategory, mappedLedger, 0L, "同名分类", 2, "parent", 1, 0);
        jdbcTemplate.update("INSERT INTO category(id,ledger_id,parent_id,name,type,icon,sort,status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                childCategory, mappedLedger, parentCategory, "同名分类", 2, "child", 1, 0);

        BillPageScopeBO scope = scopePage("SELECTED", List.of(str(mappedLedger)), null, 10);
        BillPageScopeVO first = billService.getBillPageScope(scope);
        assertEquals(List.of(str(archivedWallet), str(targetWallet), str(ordinaryDisabledWallet)),
                first.getWallets().stream().map(w -> w.getId()).toList());
        assertEquals(List.of(Boolean.TRUE, Boolean.FALSE, Boolean.FALSE),
                first.getWallets().stream().map(w -> w.getArchivedMergeSource()).toList());
        assertEquals(List.of("微信", "微信", "微信"),
                first.getWallets().stream().map(w -> w.getName()).toList());
        assertEquals("0", first.getCategories().stream().filter(c -> str(parentCategory).equals(c.getId()))
                .findFirst().orElseThrow().getParentId());
        assertEquals(str(parentCategory), first.getCategories().stream()
                .filter(c -> str(childCategory).equals(c.getId())).findFirst().orElseThrow().getParentId());

        // 同一映射旧 ID 在启用状态不应被误标归档；普通停用同名钱包始终不是该映射来源。
        jdbcTemplate.update("UPDATE wallet SET status=0 WHERE id=?", archivedWallet);
        BillPageScopeVO sourceReenabled = billService.getBillPageScope(scope);
        assertEquals(Boolean.FALSE, sourceReenabled.getWallets().stream()
                .filter(w -> str(archivedWallet).equals(w.getId())).findFirst().orElseThrow().getArchivedMergeSource());

        // 保留旧单账本分页的既有查询行为（HTTP GET wrapper 未改）。
        insertBill(BILL_A1, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "9.00",
                "2026-12-05 12:00:00", "old-page-compat");
        BillPageBO oldPageBO = new BillPageBO();
        oldPageBO.setLedgerId(LEDGER_A);
        oldPageBO.setPageNo(1);
        oldPageBO.setPageSize(10);
        var oldPage = billService.getBillPage(oldPageBO);
        assertEquals(1, oldPage.getList().size());
        assertEquals(LEDGER_A, oldPage.getList().get(0).getLedgerId());
    }

    @Test
    @Timeout(60)
    void scopedBillPageRepresentativeDistributionUsesExistingLedgerTimeIndex() {
        long base = 2092527587195200000L;
        for (int i = 0; i < 2400; i++) {
            long ledger = i % 2 == 0 ? LEDGER_A : LEDGER_B;
            long wallet = i % 2 == 0 ? WALLET_A_CNY : WALLET_B_CNY;
            int day = 1 + (i % 31);
            int hour = i % 24;
            insertBill(base + i, ledger, wallet, CAT_EXPENSE, 1, "1.00",
                    String.format("2026-12-%02d %02d:00:00", day, hour), "scope-bulk-" + i);
        }
        jdbcTemplate.execute("ANALYZE TABLE bill");

        long started = System.nanoTime();
        BillPageScopeVO page = billService.getBillPageScope(scopePage(
                "ALL", null, "2027-01-01 00:00:00", 50));
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertEquals(50, page.getList().size());
        assertTrue(page.getHasMore());
        assertNotNull(page.getNextCursor());
        assertTrue(elapsedMillis < 20_000, "scope page real SQL round trip took " + elapsedMillis + "ms");

        List<Map<String, Object>> indexes = jdbcTemplate.queryForList("SHOW INDEX FROM bill");
        assertTrue(indexes.stream().anyMatch(row -> "idx_ledger_time".equals(row.get("Key_name"))),
                "bill 表应保留既有 idx_ledger_time 索引");
        List<Map<String, Object>> plan = jdbcTemplate.queryForList(
                "EXPLAIN SELECT b.id FROM bill b "
                        + "JOIN ledger l ON l.id=b.ledger_id AND l.user_id=? AND l.deleted=0 AND l.status=0 "
                        + "LEFT JOIN wallet w ON w.id=b.wallet_id AND w.ledger_id=b.ledger_id AND w.deleted=0 "
                        + "LEFT JOIN wallet fw ON fw.id=b.from_wallet_id AND fw.ledger_id=b.ledger_id "
                        + "AND fw.deleted=0 AND b.from_wallet_id<>0 "
                        + "LEFT JOIN category c ON c.id=b.category_id AND c.deleted=0 "
                        + "AND (c.ledger_id=0 OR c.ledger_id=b.ledger_id) "
                        + "WHERE b.deleted=0 AND b.ledger_id IN (?,?) AND b.bill_time<? "
                        + "ORDER BY b.bill_time DESC,b.id DESC LIMIT 51",
                USER_ID, LEDGER_A, LEDGER_B, Timestamp.valueOf("2027-01-01 00:00:00"));
        System.out.println("BILL_PAGE_SCOPE_MYSQL rows=2400 firstPage=50 elapsedMs=" + elapsedMillis
                + " explain=" + plan);
        assertTrue(plan.stream().anyMatch(row -> "b".equals(row.get("table"))
                        && "idx_ledger_time".equals(row.get("key"))
                        && ("ref".equals(row.get("type")) || "range".equals(row.get("type")))),
                "新增范围页代表性查询应使用既有 idx_ledger_time（ref 或 range）: " + plan);
    }

    @Test
    void globalPaginationUsesTimeThenIdAndSubtotalIsWholeDay() {
        // 同一秒内 6 笔跨 A/B；ID 越大越靠前，验证全局稳定排序
        long base = 2092527587195000000L;
        for (int i = 1; i <= 6; i++) {
            long ledger = i % 2 == 0 ? LEDGER_A : LEDGER_B;
            long wallet = i % 2 == 0 ? WALLET_A_CNY : WALLET_B_CNY;
            insertBill(base + i, ledger, wallet, CAT_EXPENSE, 1, String.valueOf(i) + ".00",
                    "2026-12-05 12:00:00", "same-second-" + i);
        }

        BillCalendarDayScopeVO page1 = billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 1, 2));
        BillCalendarDayScopeVO page2 = billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 2, 2));
        BillCalendarDayScopeVO page3 = billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 3, 2));

        assertEquals(6L, page1.getTotal());
        assertEquals(Arrays.asList(str(base + 6), str(base + 5)), ids(page1));
        assertEquals(Arrays.asList(str(base + 4), str(base + 3)), ids(page2));
        assertEquals(Arrays.asList(str(base + 2), str(base + 1)), ids(page3));
        // 全天小计 1+2+...+6=21，不是本页 11/7/3
        assertAmount("21.00", page1.getDayExpense());
        assertAmount("21.00", page2.getDayExpense());
        assertAmount("21.00", page3.getDayExpense());

        CalendarMonthScopeVO month = statsService.getCalendarMonthScope(monthBO("ALL", null));
        assertAmount("21.00", month.getTotalExpense());
        assertAmount("21.00", day(month, "2026-12-05").getExpenseAmount());
    }

    @Test
    void mixedAndUnknownCurrencyKeepDetailsButMakeAmountsUnavailable() {
        insertBill(BILL_A1, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "10.00",
                "2026-12-05 12:00:00", "cny");
        insertBill(BILL_B1, LEDGER_B, WALLET_B_USD, CAT_EXPENSE, 1, "20.00",
                "2026-12-05 13:00:00", "usd");

        CalendarMonthScopeVO month = statsService.getCalendarMonthScope(monthBO("ALL", null));
        assertFalse(month.getAmountsAvailable());
        assertNull(month.getTotalExpense());
        assertNull(month.getTotalIncome());
        assertNull(month.getBalance());
        assertNull(day(month, "2026-12-05").getExpenseAmount());

        BillCalendarDayScopeVO mixedDay = billService.getCalendarDayScope(
                dayBO("ALL", null, "2026-12-05", 1, 50));
        assertFalse(mixedDay.getAmountsAvailable());
        assertNull(mixedDay.getDayExpense());
        assertNull(mixedDay.getDayIncome());
        assertEquals(2L, mixedDay.getTotal());
        assertEquals("USD", mixedDay.getList().get(0).getWalletCurrency());
        assertEquals("CNY", mixedDay.getList().get(1).getWalletCurrency());
        assertAmount("20.00", mixedDay.getList().get(0).getAmount());

        // 未知币种（钱包不存在）：仍保留明细，但金额合计不可用且币种为 null
        insertBill(BILL_C1, LEDGER_A, 2092527587194163999L, CAT_EXPENSE, 1, "7.00",
                "2026-12-06 09:00:00", "unknown-wallet");
        CalendarMonthScopeVO unknownMonth = statsService.getCalendarMonthScope(monthBO("ALL", null));
        assertFalse(unknownMonth.getAmountsAvailable());
        assertNull(unknownMonth.getTotalExpense());
        BillCalendarDayScopeVO unknownDay = billService.getCalendarDayScope(
                dayBO("SELECTED", List.of(str(LEDGER_A)), "2026-12-06", 1, 50));
        assertFalse(unknownDay.getAmountsAvailable());
        assertNull(unknownDay.getDayExpense());
        assertEquals(1L, unknownDay.getTotal());
        assertNull(unknownDay.getList().get(0).getWalletCurrency());
        assertAmount("7.00", unknownDay.getList().get(0).getAmount());
    }

    @Test
    void oldSingleLedgerApisRemainSingleLedgerAndUnaffected() {
        insertCoreBills();

        CalendarMonthVO oldA = statsService.getCalendarMonth(LEDGER_A, "2026-12");
        assertAmount("11.00", oldA.getTotalExpense());
        assertAmount("0.00", oldA.getTotalIncome());

        CalendarMonthVO oldB = statsService.getCalendarMonth(LEDGER_B, "2026-12");
        assertAmount("20.00", oldB.getTotalExpense());
        assertAmount("5.00", oldB.getTotalIncome());

        List<BillDailyGroupVO> oldGroupsA = billService.getDailyGroup(LEDGER_A, "2026-12");
        int oldCountA = oldGroupsA.stream().mapToInt(g -> g.getBills().size()).sum();
        assertEquals(2, oldCountA);
        for (BillDailyGroupVO group : oldGroupsA) {
            group.getBills().forEach(b -> assertEquals(LEDGER_A, b.getLedgerId()));
        }
    }

    @Test
    @Timeout(60)
    void representativeScaleRoundTripUsesLedgerTimeIndex() {
        // 2400 条跨两账本、覆盖整月，作为有代表性数据规模的真实往返
        long base = 2092527587196000000L;
        for (int i = 0; i < 2400; i++) {
            long ledger = i % 2 == 0 ? LEDGER_A : LEDGER_B;
            long wallet = i % 2 == 0 ? WALLET_A_CNY : WALLET_B_CNY;
            int day = 1 + (i % 31);
            int hour = i % 24;
            insertBill(base + i, ledger, wallet, CAT_EXPENSE, 1, "1.00",
                    String.format("2026-12-%02d %02d:00:00", day, hour), "bulk-" + i);
        }
        jdbcTemplate.execute("ANALYZE TABLE bill");

        assertTimeout(Duration.ofSeconds(20), () -> {
            CalendarMonthScopeVO month = statsService.getCalendarMonthScope(monthBO("ALL", null));
            assertAmount("2400.00", month.getTotalExpense());
            assertEquals(31, month.getDays().size());
            BillCalendarDayScopeVO page = billService.getCalendarDayScope(
                    dayBO("ALL", null, "2026-12-05", 1, 50));
            assertEquals(50, page.getList().size());
        });

        // 现有索引存在性
        List<Map<String, Object>> indexes = jdbcTemplate.queryForList("SHOW INDEX FROM bill");
        assertTrue(indexes.stream().anyMatch(row -> "idx_ledger_time".equals(row.get("Key_name"))),
                "bill 表应保留既有 idx_ledger_time 索引: " + indexes);

        // 与日明细实际查询同形的计划：单日范围应命中 (ledger_id, bill_time) 现有索引
        List<Map<String, Object>> plan = jdbcTemplate.queryForList(
                "EXPLAIN SELECT b.id FROM bill b "
                        + "JOIN ledger l ON l.id = b.ledger_id AND l.deleted = 0 "
                        + "LEFT JOIN category c ON c.id = b.category_id AND c.deleted = 0 "
                        + "LEFT JOIN wallet w ON w.id = b.wallet_id AND w.deleted = 0 "
                        + "LEFT JOIN wallet fw ON fw.id = b.from_wallet_id AND fw.deleted = 0 "
                        + "AND b.from_wallet_id <> 0 "
                        + "WHERE b.deleted = 0 AND b.bill_time >= ? AND b.bill_time < ? "
                        + "AND b.ledger_id IN (?,?) "
                        + "ORDER BY b.bill_time DESC, b.id DESC LIMIT 50",
                Timestamp.valueOf("2026-12-05 00:00:00"),
                Timestamp.valueOf("2026-12-06 00:00:00"),
                LEDGER_A, LEDGER_B);
        assertFalse(plan.isEmpty());
        boolean billUsesLedgerTimeIndex = plan.stream().anyMatch(row ->
                "idx_ledger_time".equals(row.get("key")) && "range".equals(row.get("type")));
        assertTrue(billUsesLedgerTimeIndex, "日明细范围查询应以 range 使用 idx_ledger_time，实际计划: " + plan);
    }

    private void resetBase() {
        insertLedger(LEDGER_A, USER_ID, "IT 日常", 1, 0);
        insertLedger(LEDGER_B, USER_ID, "IT 旅行", 2, 0);
        insertLedger(LEDGER_C_DISABLED, USER_ID, "IT 停用", 99, 1);
        insertLedger(LEDGER_D_OTHER, OTHER_USER_ID, "IT 他人", 1, 0);

        insertWallet(WALLET_A_CNY, LEDGER_A, "A 现金", "CNY");
        insertWallet(WALLET_B_CNY, LEDGER_B, "B 微信", "CNY");
        insertWallet(WALLET_B_USD, LEDGER_B, "B 美元", "USD");
        insertWallet(WALLET_C, LEDGER_C_DISABLED, "C 钱包", "CNY");
        insertWallet(WALLET_D, LEDGER_D_OTHER, "D 钱包", "CNY");

        insertCategory(CAT_EXPENSE, 0, "餐饮", "canyinmeishi", 1);
        insertCategory(CAT_INCOME, 0, "工资", "gongzi", 2);
    }

    private void insertCoreBills() {
        insertBill(BILL_A1, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "10.00",
                "2026-12-05 12:00:00", "A 午餐");
        insertBill(BILL_A2, LEDGER_A, WALLET_A_CNY, CAT_EXPENSE, 1, "1.00",
                "2026-12-01 00:00:00", "A 月初");
        insertBill(BILL_B1, LEDGER_B, WALLET_B_CNY, CAT_EXPENSE, 1, "20.00",
                "2026-12-05 12:00:00", "B 晚餐");
        insertBill(BILL_B2, LEDGER_B, WALLET_B_CNY, CAT_INCOME, 2, "5.00",
                "2026-12-02 10:00:00", "B 工资");
        insertBill(BILL_C1, LEDGER_C_DISABLED, WALLET_C, CAT_EXPENSE, 1, "100.00",
                "2026-12-05 12:00:00", "C 停用");
        insertBill(BILL_D1, LEDGER_D_OTHER, WALLET_D, CAT_EXPENSE, 1, "200.00",
                "2026-12-05 12:00:00", "D 他人");
    }

    private void insertLedger(long id, long userId, String name, int sort, int status) {
        jdbcTemplate.update("INSERT INTO ledger(id,user_id,name,remark,sort,status) VALUES(?,?,?,?,?,?)",
                id, userId, name, "", sort, status);
    }

    private void insertWallet(long id, long ledgerId, String name, String currency) {
        jdbcTemplate.update("INSERT INTO wallet(id,ledger_id,name,balance,currency,type,`group`,status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                id, ledgerId, name, new BigDecimal("0.00"), currency, 11, 1, 0);
    }

    private void insertCategory(long id, long ledgerId, String name, String icon, int type) {
        jdbcTemplate.update("INSERT INTO category(id,ledger_id,parent_id,name,type,icon,sort,status) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                id, ledgerId, 0L, name, type, icon, 0, 0);
    }

    private void insertTag(long id, long ledgerId, String name) {
        jdbcTemplate.update("INSERT INTO tag(id,ledger_id,name) VALUES(?,?,?)", id, ledgerId, name);
    }

    private void insertBillTag(long id, long ledgerId, long billId, long tagId) {
        jdbcTemplate.update("INSERT INTO bill_tag(id,ledger_id,bill_id,tag_id) VALUES(?,?,?,?)",
                id, ledgerId, billId, tagId);
    }

    private void insertBill(long id, long ledgerId, long walletId, long categoryId, int type,
                            String amount, String billTime, String remark) {
        insertBill(id, ledgerId, walletId, categoryId, type, amount, billTime, remark, 0, 1);
    }

    private void insertBill(long id, long ledgerId, long walletId, long categoryId, int type,
                            String amount, String billTime, String remark,
                            int excludeFromStat, int sourceType) {
        jdbcTemplate.update("INSERT INTO bill(id,ledger_id,wallet_id,from_wallet_id,category_id,type,amount,"
                        + "bill_time,remark,exclude_from_stat,exclude_from_budget,source_type) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, walletId, 0L, categoryId, type, new BigDecimal(amount),
                Timestamp.valueOf(billTime), remark, excludeFromStat, 0, sourceType);
    }

    private StatsCalendarScopeBO monthBO(String scope, List<String> ledgerIds) {
        StatsCalendarScopeBO bo = new StatsCalendarScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ledgerIds);
        bo.setMonth("2026-12");
        return bo;
    }

    private BillCalendarDayScopeBO dayBO(String scope, List<String> ledgerIds, String date,
                                         int pageNo, int pageSize) {
        BillCalendarDayScopeBO bo = new BillCalendarDayScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ledgerIds);
        bo.setDate(date);
        bo.setPageNo(pageNo);
        bo.setPageSize(pageSize);
        return bo;
    }

    private BillPageScopeBO scopePage(String scope, List<String> ledgerIds, String end, int pageSize) {
        BillPageScopeBO bo = new BillPageScopeBO();
        bo.setScope(scope);
        bo.setLedgerIds(ledgerIds);
        bo.setBillTimeEnd(end);
        bo.setPageSize(pageSize);
        return bo;
    }

    private void assertBillScopeInvalid(BillPageScopeBO bo) {
        ServiceException e = assertThrows(ServiceException.class, () -> billService.getBillPageScope(bo));
        assertEquals(ErrorCodeConstants.LEDGER_SCOPE_INVALID.getCode(), e.getCode());
    }

    private void assertScopeInvalid(StatsCalendarScopeBO bo) {
        ServiceException e = assertThrows(ServiceException.class,
                () -> statsService.getCalendarMonthScope(bo));
        assertEquals(ErrorCodeConstants.LEDGER_SCOPE_INVALID.getCode(), e.getCode());
    }

    private static CalendarMonthVO.DayItem day(CalendarMonthScopeVO vo, String date) {
        return vo.getDays().stream().filter(d -> date.equals(d.getDate())).findFirst().orElseThrow();
    }

    private static List<String> ids(BillCalendarDayScopeVO vo) {
        List<String> ids = new ArrayList<>(vo.getList().size());
        for (BillScopeDailyItemVO item : vo.getList()) {
            ids.add(item.getId());
        }
        return ids;
    }

    private static void assertAmount(String expected, BigDecimal actual) {
        assertNotNull(actual, "金额不应为 null");
        assertEquals(0, new BigDecimal(expected).compareTo(actual));
    }

    private static String str(long id) {
        return String.valueOf(id);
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
        String sql = new String(new ClassPathResource("mysql/calendar_scope_it_schema.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return Arrays.stream(sql.split(";"))
                .map(String::trim)
                .filter(statement -> !statement.isEmpty())
                .toList();
    }

}
