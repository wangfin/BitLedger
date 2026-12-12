package com.bitledger.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.vo.StatsTopExpenseVO;
import com.bitledger.service.impl.LedgerServiceImpl;
import com.bitledger.service.impl.StatsServiceImpl;
import com.bitledger.utils.GlobalErrorCodeConstants;
import com.bitledger.utils.ServiceException;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mybatis.spring.annotation.MapperScan;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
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
 * 统计大额支出（{@code StatsMapper.selectTopExpenses}）真实 MySQL 集成测试
 * （默认 127.0.0.1:3318 / 合成库 bitledger_stats_top_expenses_it）。
 * <p>覆盖：金额降序 + 同额 bill_time/id 兜底、limit 1/10/缺省与越界、仅 type=1、
 * exclude_from_stat 排除、时间左闭右开、分类/钱包名与已删分类/钱包的 left join 空名、
 * 跨账本隔离；以及 12,000 笔合成账单下的 Top10 往返耗时与真实 EXPLAIN（仅记录索引/
 * filesort 事实，不新增索引、不改 schema）。不启动完整 Spring Boot，不连接生产或既有账本库。
 */
@EnabledIfSystemProperty(named = "bitledger.it.mysql", matches = "true",
        disabledReason = "需显式 -Dbitledger.it.mysql=true 并启动专用回环 MySQL（默认端口 3318）")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = StatsTopExpensesMysqlIT.ItConfig.class)
@ActiveProfiles("stats-top-expenses-it")
class StatsTopExpensesMysqlIT {

    /** 专用合成库名，固定且不与业务库共用。 */
    private static final String SCHEMA = "bitledger_stats_top_expenses_it";
    /** 缺省只接受显式回环字面量。 */
    private static final String DEFAULT_HOST = "127.0.0.1";
    /** 独立实例专用端口（不复用 3306/既有账本实例）。 */
    private static final int DEFAULT_PORT = 3318;

    private static final long USER_ID = 970_001L;
    private static final long OTHER_USER_ID = 970_002L;

    private static final long LEDGER_A = 970_010L;
    private static final long LEDGER_B = 970_011L;
    private static final long LEDGER_OTHER = 970_012L;

    private static final long WALLET_A1 = 970_020L;
    private static final long WALLET_A2 = 970_021L;
    private static final long WALLET_A_DELETED = 970_022L;
    private static final long WALLET_B1 = 970_023L;
    private static final long WALLET_OTHER = 970_024L;
    private static final long WALLET_A3 = 970_025L;
    private static final long WALLET_A4 = 970_026L;
    private static final long WALLET_B2 = 970_027L;

    private static final long CAT_FOOD = 970_030L;
    private static final long CAT_SHOPPING = 970_031L;
    private static final long CAT_DELETED = 970_032L;
    private static final long CAT_INCOME = 970_033L;
    private static final long SCALE_CAT_1 = 970_034L;
    private static final long SCALE_CAT_2 = 970_035L;
    private static final long SCALE_CAT_3 = 970_036L;
    private static final long SCALE_CAT_4 = 970_037L;

    private static final LocalDateTime RANGE_START = LocalDateTime.of(2026, 12, 1, 0, 0);
    private static final LocalDateTime RANGE_END = LocalDateTime.of(2027, 1, 1, 0, 0);

    /** 规模样本跨 12 个月，按整年区间验证万级往返。 */
    private static final LocalDateTime YEAR_START = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final LocalDateTime YEAR_END = LocalDateTime.of(2027, 1, 1, 0, 0);

    /** 与服务端 selectTopExpenses 同构的 SQL，仅用于 EXPLAIN 记录访问计划。 */
    private static final String TOP_SQL = "SELECT b.id AS billId, b.bill_time AS billTime, b.amount AS amount, "
            + "c.name AS categoryName, w.name AS walletName FROM bill b "
            + "LEFT JOIN category c ON c.id = b.category_id AND c.deleted = 0 "
            + "LEFT JOIN wallet w ON w.id = b.wallet_id AND w.deleted = 0 "
            + "WHERE b.ledger_id = ? AND b.deleted = 0 AND b.bill_time >= ? AND b.bill_time < ? "
            + "AND b.type = 1 AND b.exclude_from_stat = 0 "
            + "ORDER BY b.amount DESC, b.bill_time DESC, b.id DESC LIMIT ?";

    @Autowired
    private StatsService statsService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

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
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "stats_top_expenses_it"));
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
    void orderFilterRangeAndJoinNamesFollowSqlSemantics() {
        insertSemanticBills();

        // 缺省 limit=10：金额降序；同额 bill_time 降序；同额同时刻 id 降序
        List<StatsTopExpenseVO> list = statsService.getTopExpenses(LEDGER_A, RANGE_START, RANGE_END, null);
        assertEquals(Arrays.asList(970_102L, 970_104L, 970_105L, 970_103L, 970_110L,
                        970_101L, 970_114L, 970_115L, 970_116L),
                ids(list), "Top 应按 amount DESC, bill_time DESC, id DESC");
        assertEquals(9, list.size());
        assertEquals(0, new BigDecimal("300.00").compareTo(list.get(0).getAmount()));

        // 金额是首要排序键：200 元（12-04）排在 100 元（12-05）之前
        assertEquals(200, list.get(2).getAmount().intValue());
        assertEquals(LocalDateTime.of(2026, 12, 4, 8, 0), list.get(2).getBillTime());
        assertEquals(100, list.get(5).getAmount().intValue());
        assertEquals(LocalDateTime.of(2026, 12, 5, 10, 0), list.get(5).getBillTime());

        // 同额同时刻：id 大者在前（970105 > 970103）
        assertEquals(970_105L, list.get(2).getBillId());
        assertEquals(970_103L, list.get(3).getBillId());

        // 左闭右开：12-01 00:00 计入，01-01 00:00 不计入
        assertTrue(ids(list).contains(970_110L), "区间左端 12-01 00:00:00 应计入");
        assertFalse(ids(list).contains(970_111L), "区间右端 01-01 00:00:00 不应计入");

        // 仅 type=1 且 exclude_from_stat=0，软删账单不参与
        assertFalse(ids(list).contains(970_106L), "exclude_from_stat=1 应排除");
        assertFalse(ids(list).contains(970_107L), "type=2 收入应排除");
        assertFalse(ids(list).contains(970_108L), "type=3 转账应排除");
        assertFalse(ids(list).contains(970_109L), "deleted=1 账单应排除");

        // 跨账本隔离：他账本（同用户）与他人账本单据均不出现
        assertFalse(ids(list).contains(970_112L), "同用户另一账本账单不应出现");
        assertFalse(ids(list).contains(970_113L), "他人账本账单不应出现");

        // 分类/钱包名按 id 关联；已删分类/钱包与不存在分类按 SQL 实际语义返回空名
        assertEquals("购物", row(list, 970_102L).getCategoryName());
        assertEquals("招商银行", row(list, 970_102L).getWalletName());
        assertEquals("餐饮", row(list, 970_101L).getCategoryName());
        assertEquals("招商银行", row(list, 970_101L).getWalletName());
        assertNull(row(list, 970_114L).getWalletName(), "已删钱包 left join 无匹配，名称为空");
        assertEquals("餐饮", row(list, 970_114L).getCategoryName());
        assertNull(row(list, 970_115L).getCategoryName(), "已删分类 left join 无匹配，名称为空");
        assertEquals("招商银行", row(list, 970_115L).getWalletName());
        assertNull(row(list, 970_116L).getCategoryName(), "不存在的分类 id 名称为空");
        assertEquals("招商银行", row(list, 970_116L).getWalletName());

        // limit=1 与缺省/显式 10 的边界
        List<StatsTopExpenseVO> one = statsService.getTopExpenses(LEDGER_A, RANGE_START, RANGE_END, 1);
        assertEquals(List.of(970_102L), ids(one));
        List<StatsTopExpenseVO> ten = statsService.getTopExpenses(LEDGER_A, RANGE_START, RANGE_END, 10);
        assertEquals(ids(list), ids(ten));

        // 越界条数显式拒绝，不静默截断
        ServiceException zero = assertThrows(ServiceException.class,
                () -> statsService.getTopExpenses(LEDGER_A, RANGE_START, RANGE_END, 0));
        assertEquals(ErrorCodeConstants.STATS_LIMIT_INVALID.getCode(), zero.getCode());
        ServiceException tooMany = assertThrows(ServiceException.class,
                () -> statsService.getTopExpenses(LEDGER_A, RANGE_START, RANGE_END, 11));
        assertEquals(ErrorCodeConstants.STATS_LIMIT_INVALID.getCode(), tooMany.getCode());

        // 归属校验走真实 ledger 表：他人账本拒绝，账本 B 只返回自己的账单
        ServiceException forbidden = assertThrows(ServiceException.class,
                () -> statsService.getTopExpenses(LEDGER_OTHER, RANGE_START, RANGE_END, 10));
        assertEquals(GlobalErrorCodeConstants.FORBIDDEN.getCode(), forbidden.getCode());

        List<StatsTopExpenseVO> ledgerB = statsService.getTopExpenses(LEDGER_B, RANGE_START, RANGE_END, 10);
        assertEquals(List.of(970_112L), ids(ledgerB));
        assertEquals(0, new BigDecimal("500.00").compareTo(ledgerB.get(0).getAmount()));
    }

    @Test
    @Timeout(180)
    void tenThousandBillsTopTenKeepsOrderAndRecordsAccessPlan() {
        insertScaleBills();
        jdbcTemplate.execute("ANALYZE TABLE bill");

        long ledgerACount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE ledger_id = ? AND deleted = 0 AND type = 1 "
                        + "AND exclude_from_stat = 0 AND bill_time >= ? AND bill_time < ?",
                Long.class, LEDGER_A, Timestamp.valueOf(YEAR_START), Timestamp.valueOf(YEAR_END));
        assertTrue(ledgerACount >= 10_000L, "规模样本应 >= 10,000 笔，实际: " + ledgerACount);

        List<Map<String, Object>> indexes = jdbcTemplate.queryForList("SHOW INDEX FROM bill");
        List<String> indexNames = indexes.stream().map(row -> String.valueOf(row.get("Key_name")))
                .distinct().toList();
        System.out.println("[IT] bill 索引: " + indexNames);
        assertTrue(indexNames.contains("idx_ledger_time"), "bill 表应保留 idx_ledger_time");

        // 预热一次，再记录 3 次真实往返耗时（个人规模证据，仅本机）
        statsService.getTopExpenses(LEDGER_A, YEAR_START, YEAR_END, 10);
        List<StatsTopExpenseVO> list = null;
        long[] elapsedMs = new long[3];
        for (int i = 0; i < elapsedMs.length; i++) {
            long startNanos = System.nanoTime();
            list = statsService.getTopExpenses(LEDGER_A, YEAR_START, YEAR_END, 10);
            elapsedMs[i] = (System.nanoTime() - startNanos) / 1_000_000L;
        }
        System.out.println("[IT] ledgerA 年内支出 " + ledgerACount + " 笔, Top10 耗时(ms): "
                + Arrays.toString(elapsedMs));
        assertNotNull(list);
        assertEquals(10, list.size());

        // 金额非递增
        for (int i = 1; i < list.size(); i++) {
            assertTrue(list.get(i - 1).getAmount().compareTo(list.get(i).getAmount()) >= 0,
                    "第 " + i + " 行金额应不大于前一行");
        }
        // 同额时 bill_time/id 降序
        for (int i = 1; i < list.size(); i++) {
            StatsTopExpenseVO previous = list.get(i - 1);
            StatsTopExpenseVO current = list.get(i);
            if (previous.getAmount().compareTo(current.getAmount()) == 0) {
                int timeCompare = previous.getBillTime().compareTo(current.getBillTime());
                assertTrue(timeCompare > 0 || (timeCompare == 0 && previous.getBillId() > current.getBillId()),
                        "同额时应按 bill_time DESC, id DESC 兜底，位置: " + i);
            }
        }

        // 覆盖性：首行等于区间最大金额；比末行金额更大者不足 10 笔（证明未漏出真正的大额）
        BigDecimal maxAmount = jdbcTemplate.queryForObject(
                "SELECT MAX(amount) FROM bill WHERE ledger_id = ? AND deleted = 0 AND type = 1 "
                        + "AND exclude_from_stat = 0 AND bill_time >= ? AND bill_time < ?",
                BigDecimal.class, LEDGER_A, Timestamp.valueOf(YEAR_START), Timestamp.valueOf(YEAR_END));
        assertNotNull(maxAmount);
        assertEquals(0, maxAmount.compareTo(list.get(0).getAmount()));
        Integer greaterThanLast = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE ledger_id = ? AND deleted = 0 AND type = 1 "
                        + "AND exclude_from_stat = 0 AND bill_time >= ? AND bill_time < ? AND amount > ?",
                Integer.class, LEDGER_A, Timestamp.valueOf(YEAR_START), Timestamp.valueOf(YEAR_END),
                list.get(list.size() - 1).getAmount());
        assertNotNull(greaterThanLast);
        assertTrue(greaterThanLast < 10, "比末行金额更大的账单不应 >= 10 笔，实际: " + greaterThanLast);

        // 返回行必须都属于本账本（跨账本隔离在规模数据下仍成立）
        for (StatsTopExpenseVO vo : list) {
            Integer owned = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM bill WHERE id = ? AND ledger_id = ?",
                    Integer.class, vo.getBillId(), LEDGER_A);
            assertEquals(1, owned, "返回账单 " + vo.getBillId() + " 不属于账本 A");
        }

        // 记录真实访问计划（是否 filesort/索引使用如实输出，不因此改 schema）
        List<Map<String, Object>> plan = jdbcTemplate.queryForList("EXPLAIN " + TOP_SQL,
                LEDGER_A, Timestamp.valueOf(YEAR_START), Timestamp.valueOf(YEAR_END), 10);
        assertFalse(plan.isEmpty());
        plan.forEach(row -> System.out.println("[IT] EXPLAIN(year) " + row));

        // 月窗口（前端月视图的常见区间）同口径记录一次，便于对照索引使用
        List<Map<String, Object>> monthPlan = jdbcTemplate.queryForList("EXPLAIN " + TOP_SQL,
                LEDGER_A, Timestamp.valueOf("2026-03-01 00:00:00"), Timestamp.valueOf("2026-04-01 00:00:00"), 10);
        assertFalse(monthPlan.isEmpty());
        monthPlan.forEach(row -> System.out.println("[IT] EXPLAIN(month) " + row));

        // 一年内 1.0 万笔的个人规模下，Top10 应在宽松上限内完成并返回有序结果
        assertTimeout(Duration.ofSeconds(20), () -> {
            List<StatsTopExpenseVO> again = statsService.getTopExpenses(LEDGER_A, YEAR_START, YEAR_END, 10);
            assertEquals(10, again.size());
        });
    }

    /**
     * 语义样本：覆盖排序三层兜底、过滤、边界、空名与跨账本。
     */
    private void insertSemanticBills() {
        insertBill(970_101L, LEDGER_A, WALLET_A1, CAT_FOOD, 1, "100.00", "2026-12-05 10:00:00", "base", 0, 0);
        insertBill(970_102L, LEDGER_A, WALLET_A1, CAT_SHOPPING, 1, "300.00", "2026-12-03 09:00:00", "tie-newer", 0, 0);
        insertBill(970_103L, LEDGER_A, WALLET_A2, CAT_FOOD, 1, "200.00", "2026-12-04 08:00:00", "tie-lower-id", 0, 0);
        insertBill(970_104L, LEDGER_A, WALLET_A1, CAT_FOOD, 1, "300.00", "2026-12-02 09:00:00", "tie-older", 0, 0);
        insertBill(970_105L, LEDGER_A, WALLET_A2, CAT_SHOPPING, 1, "200.00", "2026-12-04 08:00:00", "tie-higher-id", 0, 0);
        insertBill(970_106L, LEDGER_A, WALLET_A1, CAT_FOOD, 1, "999.00", "2026-12-06 10:00:00", "excluded", 1, 0);
        insertBill(970_107L, LEDGER_A, WALLET_A1, CAT_INCOME, 2, "888.00", "2026-12-06 11:00:00", "income", 0, 0);
        insertBill(970_108L, LEDGER_A, WALLET_A1, 0L, 3, "777.00", "2026-12-06 12:00:00", "transfer", 0, 0);
        insertBill(970_109L, LEDGER_A, WALLET_A1, CAT_FOOD, 1, "555.00", "2026-12-06 13:00:00", "deleted", 0, 1);
        insertBill(970_110L, LEDGER_A, WALLET_A1, CAT_FOOD, 1, "150.00", "2026-12-01 00:00:00", "left-closed", 0, 0);
        insertBill(970_111L, LEDGER_A, WALLET_A1, CAT_FOOD, 1, "160.00", "2027-01-01 00:00:00", "right-open", 0, 0);
        insertBill(970_112L, LEDGER_B, WALLET_B1, CAT_FOOD, 1, "500.00", "2026-12-05 10:00:00", "other-ledger", 0, 0);
        insertBill(970_113L, LEDGER_OTHER, WALLET_OTHER, CAT_FOOD, 1, "600.00", "2026-12-05 10:00:00", "other-user", 0, 0);
        insertBill(970_114L, LEDGER_A, WALLET_A_DELETED, CAT_FOOD, 1, "90.00", "2026-12-07 10:00:00", "deleted-wallet", 0, 0);
        insertBill(970_115L, LEDGER_A, WALLET_A1, CAT_DELETED, 1, "80.00", "2026-12-08 10:00:00", "deleted-category", 0, 0);
        insertBill(970_116L, LEDGER_A, WALLET_A1, 999_999L, 1, "70.00", "2026-12-09 10:00:00", "missing-category", 0, 0);
    }

    /**
     * 规模样本：账本 A 10,000 笔 + 账本 B 2,000 笔，跨 12 个月、多分类、多钱包。
     */
    private void insertScaleBills() {
        long[] walletsA = {WALLET_A1, WALLET_A2, WALLET_A3, WALLET_A4};
        long[] categories = {CAT_FOOD, CAT_SHOPPING, SCALE_CAT_1, SCALE_CAT_2, SCALE_CAT_3, SCALE_CAT_4};
        List<Object[]> rows = new ArrayList<>(12_000);
        long id = 971_000_000L;
        for (int i = 0; i < 10_000; i++) {
            rows.add(scaleRow(id++, LEDGER_A, walletsA[i % walletsA.length], categories[i % categories.length], i));
        }
        for (int i = 0; i < 2_000; i++) {
            long wallet = i % 2 == 0 ? WALLET_B1 : WALLET_B2;
            rows.add(scaleRow(id++, LEDGER_B, wallet, categories[i % categories.length], i));
        }
        String sql = "INSERT INTO bill(id,ledger_id,wallet_id,from_wallet_id,category_id,type,amount,"
                + "bill_time,remark,exclude_from_stat,exclude_from_budget,source_type) "
                + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?)";
        // 单事务批量写入：默认 autocommit 下每笔 INSERT 各自提交，万级样本会被 fsync 拖到分钟级
        try (Connection connection = dataSource.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                int pending = 0;
                for (Object[] row : rows) {
                    for (int i = 0; i < row.length; i++) {
                        statement.setObject(i + 1, row[i]);
                    }
                    statement.addBatch();
                    if (++pending == 1_000) {
                        statement.executeBatch();
                        pending = 0;
                    }
                }
                if (pending > 0) {
                    statement.executeBatch();
                }
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (Exception e) {
            throw new IllegalStateException("规模样本写入失败", e);
        }
        System.out.println("[IT] 已写入规模合成账单: " + rows.size());
    }

    private Object[] scaleRow(long id, long ledgerId, long walletId, long categoryId, int index) {
        String amount = String.format("%d.%02d", (index * 37) % 4300 + 1, (index * 13) % 100);
        String time = String.format("2026-%02d-%02d %02d:%02d:00",
                1 + (index % 12), 1 + (index % 28), index % 24, index % 60);
        return new Object[]{id, ledgerId, walletId, 0L, categoryId, 1, new BigDecimal(amount),
                Timestamp.valueOf(time), "scale-" + id, 0, 0, 1};
    }

    private void resetBase() {
        insertLedger(LEDGER_A, USER_ID, "IT 日常");
        insertLedger(LEDGER_B, USER_ID, "IT 旅行");
        insertLedger(LEDGER_OTHER, OTHER_USER_ID, "IT 他人");

        insertWallet(WALLET_A1, LEDGER_A, "招商银行", "1000.00", 0);
        insertWallet(WALLET_A2, LEDGER_A, "现金", "200.00", 0);
        insertWallet(WALLET_A_DELETED, LEDGER_A, "已删钱包", "0.00", 1);
        insertWallet(WALLET_B1, LEDGER_B, "现金", "50.00", 0);
        insertWallet(WALLET_OTHER, LEDGER_OTHER, "他人", "0.00", 0);
        insertWallet(WALLET_A3, LEDGER_A, "支付宝", "0.00", 0);
        insertWallet(WALLET_A4, LEDGER_A, "微信", "0.00", 0);
        insertWallet(WALLET_B2, LEDGER_B, "银行卡", "0.00", 0);

        insertCategory(CAT_FOOD, 0L, "餐饮", 1, 0);
        insertCategory(CAT_SHOPPING, 0L, "购物", 1, 0);
        insertCategory(CAT_DELETED, 0L, "已删分类", 1, 1);
        insertCategory(CAT_INCOME, 0L, "工资", 2, 0);
        insertCategory(SCALE_CAT_1, 0L, "交通", 1, 0);
        insertCategory(SCALE_CAT_2, 0L, "居住", 1, 0);
        insertCategory(SCALE_CAT_3, 0L, "娱乐", 1, 0);
        insertCategory(SCALE_CAT_4, 0L, "医疗", 1, 0);
    }

    private void insertLedger(long id, long userId, String name) {
        jdbcTemplate.update("INSERT INTO ledger(id,user_id,name,remark,sort,status) VALUES(?,?,?,?,?,?)",
                id, userId, name, "", 0, 0);
    }

    private void insertWallet(long id, long ledgerId, String name, String balance, int deleted) {
        jdbcTemplate.update("INSERT INTO wallet(id,ledger_id,name,balance,currency,type,`group`,status,deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?)",
                id, ledgerId, name, new BigDecimal(balance), "CNY", 11, 1, 0, deleted);
    }

    private void insertCategory(long id, long ledgerId, String name, int type, int deleted) {
        jdbcTemplate.update("INSERT INTO category(id,ledger_id,parent_id,name,type,icon,sort,status,deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?)",
                id, ledgerId, 0L, name, type, "", 0, 0, deleted);
    }

    private void insertBill(long id, long ledgerId, long walletId, long categoryId, int type,
                            String amount, String billTime, String remark, int excludeFromStat, int deleted) {
        jdbcTemplate.update("INSERT INTO bill(id,ledger_id,wallet_id,from_wallet_id,category_id,type,amount,"
                        + "bill_time,remark,exclude_from_stat,exclude_from_budget,source_type,deleted) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ledgerId, walletId, 0L, categoryId, type, new BigDecimal(amount),
                Timestamp.valueOf(billTime), remark, excludeFromStat, 0, 1, deleted);
    }

    private static List<Long> ids(List<StatsTopExpenseVO> list) {
        return list.stream().map(StatsTopExpenseVO::getBillId).toList();
    }

    private static StatsTopExpenseVO row(List<StatsTopExpenseVO> list, long billId) {
        return list.stream().filter(item -> Long.valueOf(billId).equals(item.getBillId()))
                .findFirst().orElseThrow();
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
        String sql = new String(new ClassPathResource("mysql/stats_top_expenses_it_schema.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return Arrays.stream(sql.split(";"))
                .map(String::trim)
                .filter(statement -> !statement.isEmpty())
                .toList();
    }

    /**
     * 最小 Spring 测试上下文：真实 DataSource / MyBatis-Plus Mapper / StatsService，
     * 不加载 Boot 自动配置、Redis、AI 或 Web 容器。
     * <p>仅在 {@code stats-top-expenses-it} Profile 下注册，避免被其它完整上下文 IT 的
     * 组件扫描当作全局 datasource 配置。
     */
    @Configuration
    @Profile("stats-top-expenses-it")
    @MapperScan("com.bitledger.mapper")
    @EnableTransactionManagement
    static class ItConfig {

        @Bean
        DataSource dataSource() {
            DriverManagerDataSource dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
            dataSource.setUrl(schemaUrl(host(), port()));
            dataSource.setUsername(user());
            dataSource.setPassword(password());
            return dataSource;
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource dataSource) throws Exception {
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            MybatisConfiguration configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            factory.setConfiguration(configuration);
            GlobalConfig globalConfig = new GlobalConfig();
            globalConfig.setBanner(false);
            globalConfig.setMetaObjectHandler(new com.bitledger.config.MybatisPlusConfig().defaultMetaObjectHandler());
            factory.setGlobalConfig(globalConfig);
            factory.setMapperLocations(new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:/mapper/**/*.xml"));
            return factory.getObject();
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        BudgetService budgetService() {
            // 本测试只走大额支出路径，预算服务仅为满足 StatsServiceImpl 的 @Resource 注入
            return Mockito.mock(BudgetService.class);
        }

        @Bean
        LedgerService ledgerService(LedgerMapper ledgerMapper, WalletMapper walletMapper, BillMapper billMapper) {
            LedgerServiceImpl service = new LedgerServiceImpl();
            ReflectionTestUtils.setField(service, "ledgerMapper", ledgerMapper);
            ReflectionTestUtils.setField(service, "walletMapper", walletMapper);
            ReflectionTestUtils.setField(service, "billMapper", billMapper);
            return service;
        }

        @Bean
        StatsService statsService(StatsMapper statsMapper, LedgerService ledgerService) {
            StatsServiceImpl service = new StatsServiceImpl();
            ReflectionTestUtils.setField(service, "statsMapper", statsMapper);
            ReflectionTestUtils.setField(service, "ledgerService", ledgerService);
            return service;
        }
    }
}
