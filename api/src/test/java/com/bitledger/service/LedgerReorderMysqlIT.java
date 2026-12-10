package com.bitledger.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.bo.LedgerBO;
import com.bitledger.pojo.bo.LedgerReorderBO;
import com.bitledger.service.impl.LedgerServiceImpl;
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
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账本整组排序真实 MySQL 集成测试（默认 127.0.0.1:3318 / 合成库 bitledger_ledger_reorder_it）。
 * <p>仅在显式 {@code -Dbitledger.it.mysql=true} 且提供专用回环实例时运行；默认 surefire 不匹配 *IT，
 * 不会触库。本类使用实际 {@link LedgerServiceImpl} 事务代理、真实 MyBatis-Plus Mapper 与
 * {@link DataSourceTransactionManager}，覆盖：启用项 1..N、停用/跨用户/钱包账单不变、只写变化行、
 * 旧快照/重复/缺失/停用/跨用户拒绝、两事务竞争只成功一次、部分写入失败整批回滚、
 * 并发新增/停用/删除/单项编辑后的旧快照拒绝，以及单项更新 sort 兼容与冲突。
 * <p>不启动完整 Spring Boot（无 Redis/AI/凭据/Web 容器），也不访问任何既有账本库。
 */
@EnabledIfSystemProperty(named = "bitledger.it.mysql", matches = "true",
        disabledReason = "需显式 -Dbitledger.it.mysql=true 并启动专用回环 MySQL（默认端口 3318）")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = LedgerReorderMysqlIT.ItConfig.class)
@ActiveProfiles("ledger-reorder-it")
class LedgerReorderMysqlIT {

    /** 专用合成库名，固定且不与业务库共用。 */
    private static final String SCHEMA = "bitledger_ledger_reorder_it";
    /** 缺省只接受显式回环字面量。 */
    private static final String DEFAULT_HOST = "127.0.0.1";
    /** 本轮独立实例的专用端口（不复用 3306/既有 3317 实例）。 */
    private static final int DEFAULT_PORT = 3318;
    /** 合成用户编号（无真实 system_user 依赖）。 */
    private static final long USER_ID = 910_001L;
    /** 另一合成用户编号（验证跨用户隔离）。 */
    private static final long OTHER_USER_ID = 910_002L;
    /** 旧更新时间，用于断言未变化的钱包/账单/账本行没有被虚假写入。 */
    private static final String OLD_TIME = "2020-01-01 00:00:00";

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private LedgerMapper ledgerMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private String suffix;
    private Long userLedger1;
    private Long userLedger2;
    private Long userLedger3;
    private Long disabledLedger;
    private Long otherLedger;
    private Long walletId;
    private Long billId;

    @BeforeAll
    static void requireOptInAndPrepareDedicatedSchema() throws Exception {
        String host = host();
        // 拒绝 "localhost"、域名、远端地址等非字面量回环，避免误连其它环境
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
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_user"));
        jdbcTemplate.update("DELETE FROM bill");
        jdbcTemplate.update("DELETE FROM wallet");
        jdbcTemplate.update("DELETE FROM ledger");
        suffix = UUID.randomUUID().toString().substring(0, 8);
        resetLedgers();
        walletId = insertWallet(userLedger1, "it-wallet-" + suffix);
        billId = insertBill(userLedger1, walletId, "it-bill-" + suffix);
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
    }

    @Test
    void reorderNormalizesActiveSortsAndLeavesDisabledOtherUserAndBusinessRowsUntouched() {
        String disabledName = ledgerName(disabledLedger);
        String otherName = ledgerName(otherLedger);
        String walletUpdateTime = updateTime("wallet", walletId);
        String billUpdateTime = updateTime("bill", billId);

        ledgerService.reorderLedgers(reorder(List.of(userLedger2, userLedger3, userLedger1)));

        // 启用项按目标顺序写 1..N
        assertEquals(1, sortOf(userLedger2));
        assertEquals(2, sortOf(userLedger3));
        assertEquals(3, sortOf(userLedger1));
        // 停用项保留原排序值，跨用户账本不受影响
        assertEquals(99, sortOf(disabledLedger));
        assertEquals(1, sortOf(otherLedger));
        assertEquals(disabledName, ledgerName(disabledLedger));
        assertEquals(otherName, ledgerName(otherLedger));
        assertEquals(OTHER_USER_ID, userIdOf(otherLedger));
        assertEquals(1, statusOf(disabledLedger));
        // 钱包/账单余额、金额与更新时间均未被排序事务触碰
        assertEquals(0, new BigDecimal("100.00").compareTo(walletBalance(walletId)));
        assertEquals(0, new BigDecimal("10.00").compareTo(billAmount(billId)));
        assertEquals(walletUpdateTime, updateTime("wallet", walletId));
        assertEquals(billUpdateTime, updateTime("bill", billId));
        assertEquals(1, billCount());
    }

    @Test
    void reorderOnlyWritesChangedRows() {
        String before1 = updateTime("ledger", userLedger1);
        String before2 = updateTime("ledger", userLedger2);
        String before3 = updateTime("ledger", userLedger3);
        // 初始 1,2,3 -> [id1,id3,id2] 目标 1,2,3：id1 不变，id3/id2 变化
        ledgerService.reorderLedgers(reorder(List.of(userLedger1, userLedger3, userLedger2)));

        assertEquals(1, sortOf(userLedger1));
        assertEquals(3, sortOf(userLedger2));
        assertEquals(2, sortOf(userLedger3));
        assertEquals(before1, updateTime("ledger", userLedger1));
        assertTrue(!before2.equals(updateTime("ledger", userLedger2)));
        assertTrue(!before3.equals(updateTime("ledger", userLedger3)));
    }

    @Test
    void reorderRejectsOwnerDisabledDuplicateMissingAndStaleSnapshotWithoutWriting() {
        // 跨用户：快照/目标包含他人启用账本
        LedgerReorderBO otherUser = reorder(List.of(userLedger1, userLedger2, userLedger3));
        addExpected(otherUser, otherLedger, sortOf(otherLedger));
        otherUser.getOrder().add(otherLedger);
        assertConflictWithoutChange(otherUser);

        // 停用：快照/目标包含当前用户停用账本
        LedgerReorderBO disabled = reorder(List.of(userLedger1, userLedger2, userLedger3));
        addExpected(disabled, disabledLedger, sortOf(disabledLedger));
        disabled.getOrder().add(disabledLedger);
        assertConflictWithoutChange(disabled);

        // 缺失：目标顺序少一个启用项
        assertConflictWithoutChange(reorder(List.of(userLedger1, userLedger2)));

        // 重复：目标顺序重复
        assertConflictWithoutChange(reorder(List.of(userLedger1, userLedger1, userLedger2, userLedger3)));

        // 旧快照：快照 sort 与库内不一致
        LedgerReorderBO stale = reorder(List.of(userLedger1, userLedger2, userLedger3));
        stale.getExpected().get(0).setSort(99);
        assertConflictWithoutChange(stale);

        // 不存在：快照/目标包含不存在的编号
        LedgerReorderBO missing = reorder(List.of(userLedger1, userLedger2, userLedger3));
        addExpected(missing, 999_999L, 0);
        missing.getOrder().add(999_999L);
        assertConflictWithoutChange(missing);
    }

    @Test
    @Timeout(120)
    void reorderSameSnapshotConcurrentOnlyOneSucceeds() throws Exception {
        LedgerReorderBO first = reorder(List.of(userLedger2, userLedger1, userLedger3));
        LedgerReorderBO second = reorder(List.of(userLedger3, userLedger2, userLedger1));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Future<Object> f1 = pool.submit(reorderTask(first, ready, go));
            Future<Object> f2 = pool.submit(reorderTask(second, ready, go));
            assertTrue(ready.await(10, TimeUnit.SECONDS), "两个重排线程应同时就绪");
            go.countDown();

            int succeeded = 0;
            int conflicted = 0;
            for (Object result : List.of(f1.get(60, TimeUnit.SECONDS), f2.get(60, TimeUnit.SECONDS))) {
                if ("OK".equals(result)) {
                    succeeded++;
                } else if (result instanceof ServiceException ex
                        && ex.getCode() == ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode()) {
                    conflicted++;
                }
            }
            // 同一快照两个不同重排：只允许一次成功，另一次必须稳定冲突
            assertEquals(1, succeeded);
            assertEquals(1, conflicted);
        } finally {
            pool.shutdownNow();
        }

        // 最终启用项仍为 1..N 且恰好是其中一个成功目标顺序
        Map<Long, Integer> expectedFirst = new LinkedHashMap<>();
        expectedFirst.put(userLedger2, 1);
        expectedFirst.put(userLedger1, 2);
        expectedFirst.put(userLedger3, 3);
        Map<Long, Integer> expectedSecond = new LinkedHashMap<>();
        expectedSecond.put(userLedger3, 1);
        expectedSecond.put(userLedger2, 2);
        expectedSecond.put(userLedger1, 3);
        Map<Long, Integer> actual = activeSorts();
        assertTrue(actual.equals(expectedFirst) || actual.equals(expectedSecond), "最终顺序应完整且唯一");
    }

    @Test
    void reorderRollsBackAllRowsWhenOneUpdateFails() {
        String triggerName = "trg_ledger_reorder_fail_" + suffix.replace("-", "");
        // 让第二次更新（id1 的 1 -> 2）失败；第一次更新（id2 的 2 -> 1）必须随事务回滚
        jdbcTemplate.execute("CREATE TRIGGER `" + triggerName + "` BEFORE UPDATE ON `ledger` FOR EACH ROW "
                + "SET NEW.sort = IF(NEW.id = " + userLedger1 + " AND NEW.sort = 2, NULL, NEW.sort)");
        try {
            LedgerReorderBO bo = reorder(List.of(userLedger2, userLedger1, userLedger3));
            assertThrows(RuntimeException.class, () -> ledgerService.reorderLedgers(bo));
        } finally {
            jdbcTemplate.execute("DROP TRIGGER IF EXISTS `" + triggerName + "`");
        }

        // 第一次更新也必须回滚，排序与更新时间保持原值
        assertEquals(2, sortOf(userLedger2));
        assertEquals(1, sortOf(userLedger1));
        assertEquals(3, sortOf(userLedger3));
        assertEquals(OLD_TIME, updateTime("ledger", userLedger2));
        assertEquals(OLD_TIME, updateTime("ledger", userLedger1));
    }

    @Test
    @Timeout(120)
    void userRangeLockBlocksConcurrentInsertUntilCommit() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            // 事务 A 用与重排相同的锁查询持有当前用户账本范围
            Future<?> lockFuture = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                ledgerMapper.selectByUserIdForUpdate(USER_ID);
                locked.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertTrue(locked.await(10, TimeUnit.SECONDS), "锁事务应已就绪");

            // 事务 B 并发新增同用户账本：应被 idx_user_id 的 next-key/gap lock 阻塞
            Future<Long> insertFuture = pool.submit(() -> insertLedger(USER_ID, "concurrent-new-" + suffix, 4, 0));
            Thread.sleep(300);
            assertFalse(insertFuture.isDone(), "并发新增应在用户范围锁释放前被阻塞");

            release.countDown();
            Long newId = insertFuture.get(30, TimeUnit.SECONDS);
            lockFuture.get(30, TimeUnit.SECONDS);
            // 提交后新增成功，原启用项排序与新增行均完整
            assertEquals(4, sortOf(newId));
            assertEquals(1, sortOf(userLedger1));
            assertEquals(2, sortOf(userLedger2));
            assertEquals(3, sortOf(userLedger3));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void staleSnapshotsAfterConcurrentNewDisableDeleteAndSingleUpdateRejected() {
        // 并发新增：快照之后多出一个启用账本
        LedgerReorderBO afterNew = reorder(List.of(userLedger2, userLedger3, userLedger1));
        insertLedger(USER_ID, "new-" + suffix, 4, 0);
        assertConflictWithoutChange(afterNew);
        resetLedgers();

        // 并发停用：快照之后一个启用账本被停用
        LedgerReorderBO afterDisable = reorder(List.of(userLedger2, userLedger3, userLedger1));
        jdbcTemplate.update("UPDATE ledger SET status = 1 WHERE id = ?", userLedger2);
        assertConflictWithoutChange(afterDisable);
        resetLedgers();

        // 并发删除：快照之后一个启用账本被逻辑删除
        LedgerReorderBO afterDelete = reorder(List.of(userLedger2, userLedger3, userLedger1));
        jdbcTemplate.update("UPDATE ledger SET deleted = b'1' WHERE id = ?", userLedger2);
        assertConflictWithoutChange(afterDelete);
        resetLedgers();

        // 旧单项保存：快照之后某个账本 sort 被单独修改
        LedgerReorderBO afterSingleUpdate = reorder(List.of(userLedger2, userLedger3, userLedger1));
        jdbcTemplate.update("UPDATE ledger SET sort = 99 WHERE id = ?", userLedger2);
        assertConflictWithoutChange(afterSingleUpdate);
    }

    @Test
    @Timeout(120)
    void concurrentDisableWhileReorderWaitsCausesConflictWithoutOverwrite() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch bUpdated = new CountDownLatch(1);
        CountDownLatch releaseB = new CountDownLatch(1);
        CountDownLatch aStarted = new CountDownLatch(1);
        try {
            Future<?> bFuture = pool.submit(() -> transactionTemplate.executeWithoutResult(status -> {
                jdbcTemplate.update("UPDATE ledger SET status = 1 WHERE id = ?", userLedger2);
                bUpdated.countDown();
                try {
                    releaseB.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
            assertTrue(bUpdated.await(10, TimeUnit.SECONDS), "停用事务应已持有行锁");

            LedgerReorderBO bo = reorder(List.of(userLedger2, userLedger3, userLedger1));
            Future<Object> aFuture = pool.submit(() -> {
                LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_user"));
                try {
                    aStarted.countDown();
                    try {
                        // 应阻塞在停用事务持有的行锁上，等其提交后看到 status=1 并冲突
                        ledgerService.reorderLedgers(bo);
                        return "OK";
                    } catch (ServiceException e) {
                        return e;
                    }
                } finally {
                    LoginUserContext.clear();
                }
            });
            assertTrue(aStarted.await(10, TimeUnit.SECONDS));
            // 给重排线程足够时间到达 SELECT ... FOR UPDATE 并阻塞
            Thread.sleep(500);
            releaseB.countDown();

            Object result = aFuture.get(30, TimeUnit.SECONDS);
            assertTrue(result instanceof ServiceException ex
                    && ex.getCode() == ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode());
            bFuture.get(30, TimeUnit.SECONDS);
        } finally {
            releaseB.countDown();
            pool.shutdownNow();
        }

        // 停用已生效，排序值未被重排覆盖
        assertEquals(1, statusOf(userLedger2));
        assertEquals(2, sortOf(userLedger2));
        assertTrue(activeSorts().keySet().stream().noneMatch(id -> id.equals(userLedger2)));
    }

    @Test
    void updateWithoutSortAndMatchingSortCompatibleAndExplicitSortRequiresExpected() {
        String walletUpdateTime = updateTime("wallet", walletId);
        String billUpdateTime = updateTime("bill", billId);

        // 不传 sort：名称更新成功，排序保持 1
        LedgerBO bo = ledgerBO(userLedger1, "renamed-" + suffix);
        bo.setSort(null);
        ledgerService.updateLedger(bo);
        assertEquals("renamed-" + suffix, ledgerName(userLedger1));
        assertEquals(1, sortOf(userLedger1));

        // 旧整对象携带库内当前 sort：兼容
        bo = ledgerBO(userLedger1, "renamed2-" + suffix);
        bo.setSort(1);
        ledgerService.updateLedger(bo);
        assertEquals("renamed2-" + suffix, ledgerName(userLedger1));
        assertEquals(1, sortOf(userLedger1));

        // 显式改 sort 但缺 expectedSort：冲突且不写
        LedgerBO noExpectedBO = ledgerBO(userLedger1, "renamed3-" + suffix);
        noExpectedBO.setSort(2);
        noExpectedBO.setExpectedSort(null);
        ServiceException noExpected = assertThrows(ServiceException.class,
                () -> ledgerService.updateLedger(noExpectedBO));
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), noExpected.getCode());
        assertEquals("renamed2-" + suffix, ledgerName(userLedger1));
        assertEquals(1, sortOf(userLedger1));

        // expectedSort 错误：冲突且不写
        LedgerBO wrongExpectedBO = ledgerBO(userLedger1, "renamed3-" + suffix);
        wrongExpectedBO.setSort(2);
        wrongExpectedBO.setExpectedSort(0);
        ServiceException wrongExpected = assertThrows(ServiceException.class,
                () -> ledgerService.updateLedger(wrongExpectedBO));
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), wrongExpected.getCode());
        assertEquals("renamed2-" + suffix, ledgerName(userLedger1));
        assertEquals(1, sortOf(userLedger1));

        // expectedSort 与库内旧值一致：允许显式改 sort
        bo = ledgerBO(userLedger1, "renamed3-" + suffix);
        bo.setSort(2);
        bo.setExpectedSort(1);
        ledgerService.updateLedger(bo);
        assertEquals("renamed3-" + suffix, ledgerName(userLedger1));
        assertEquals(2, sortOf(userLedger1));

        // 单项更新不触碰钱包/账单
        assertEquals(0, new BigDecimal("100.00").compareTo(walletBalance(walletId)));
        assertEquals(0, new BigDecimal("10.00").compareTo(billAmount(billId)));
        assertEquals(walletUpdateTime, updateTime("wallet", walletId));
        assertEquals(billUpdateTime, updateTime("bill", billId));
    }

    private void resetLedgers() {
        jdbcTemplate.update("DELETE FROM ledger");
        userLedger1 = insertLedger(USER_ID, "active-1-" + suffix, 1, 0);
        userLedger2 = insertLedger(USER_ID, "active-2-" + suffix, 2, 0);
        userLedger3 = insertLedger(USER_ID, "active-3-" + suffix, 3, 0);
        disabledLedger = insertLedger(USER_ID, "disabled-" + suffix, 99, 1);
        otherLedger = insertLedger(OTHER_USER_ID, "other-" + suffix, 1, 0);
    }

    private Long insertLedger(long userId, String name, int sort, int status) {
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status,update_time) VALUES(?,?,?,?,?,?)",
                userId, name, "", sort, status, Timestamp.valueOf(OLD_TIME));
        return jdbcTemplate.queryForObject("SELECT id FROM ledger WHERE user_id=? AND name=?",
                Long.class, userId, name);
    }

    private Long insertWallet(Long ledgerId, String name) {
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status,update_time) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                ledgerId, name, new BigDecimal("100.00"), "CNY", 1, 1, 0, Timestamp.valueOf(OLD_TIME));
        return jdbcTemplate.queryForObject("SELECT id FROM wallet WHERE ledger_id=? AND name=?",
                Long.class, ledgerId, name);
    }

    private Long insertBill(Long ledgerId, Long walletId, String remark) {
        jdbcTemplate.update("INSERT INTO bill(ledger_id,wallet_id,category_id,type,amount,bill_time,remark,update_time) "
                        + "VALUES(?,?,?,?,?,?,?,?)",
                ledgerId, walletId, 0L, 1, new BigDecimal("10.00"),
                Timestamp.valueOf("2020-01-01 10:00:00"), remark, Timestamp.valueOf(OLD_TIME));
        return jdbcTemplate.queryForObject("SELECT id FROM bill WHERE ledger_id=? AND remark=?",
                Long.class, ledgerId, remark);
    }

    private LedgerBO ledgerBO(Long id, String name) {
        LedgerBO bo = new LedgerBO();
        bo.setId(id);
        bo.setName(name);
        bo.setRemark("");
        bo.setStatus(0);
        return bo;
    }

    private LedgerReorderBO reorder(List<Long> order) {
        LedgerReorderBO bo = new LedgerReorderBO();
        List<LedgerReorderBO.ExpectedSort> expected = new ArrayList<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT id,sort FROM ledger WHERE user_id=? AND status=0 AND deleted=0 ORDER BY id", USER_ID)) {
            LedgerReorderBO.ExpectedSort item = new LedgerReorderBO.ExpectedSort();
            item.setId(((Number) row.get("id")).longValue());
            item.setSort(((Number) row.get("sort")).intValue());
            expected.add(item);
        }
        bo.setExpected(expected);
        bo.setOrder(new ArrayList<>(order));
        return bo;
    }

    private void addExpected(LedgerReorderBO bo, Long id, int sort) {
        LedgerReorderBO.ExpectedSort item = new LedgerReorderBO.ExpectedSort();
        item.setId(id);
        item.setSort(sort);
        bo.getExpected().add(item);
    }

    private void assertConflictWithoutChange(LedgerReorderBO bo) {
        Map<Long, Integer> before = activeSorts();
        ServiceException e = assertThrows(ServiceException.class, () -> ledgerService.reorderLedgers(bo));
        assertEquals(ErrorCodeConstants.LEDGER_ORDER_CONFLICT.getCode(), e.getCode());
        assertEquals(before, activeSorts());
    }

    private Callable<Object> reorderTask(LedgerReorderBO bo, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_user"));
            try {
                ready.countDown();
                if (!go.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("并发重排起点等待超时");
                }
                try {
                    ledgerService.reorderLedgers(bo);
                    return "OK";
                } catch (ServiceException e) {
                    return e;
                }
            } finally {
                LoginUserContext.clear();
            }
        };
    }

    private Map<Long, Integer> activeSorts() {
        Map<Long, Integer> result = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(
                "SELECT id,sort FROM ledger WHERE user_id=? AND status=0 AND deleted=0 ORDER BY sort,id", USER_ID)) {
            result.put(((Number) row.get("id")).longValue(), ((Number) row.get("sort")).intValue());
        }
        return result;
    }

    private int sortOf(Long id) {
        return jdbcTemplate.queryForObject("SELECT sort FROM ledger WHERE id=?", Integer.class, id);
    }

    private int statusOf(Long id) {
        return jdbcTemplate.queryForObject("SELECT status FROM ledger WHERE id=?", Integer.class, id);
    }

    private Long userIdOf(Long id) {
        return jdbcTemplate.queryForObject("SELECT user_id FROM ledger WHERE id=?", Long.class, id);
    }

    private String ledgerName(Long id) {
        return jdbcTemplate.queryForObject("SELECT name FROM ledger WHERE id=?", String.class, id);
    }

    private String updateTime(String table, Long id) {
        return jdbcTemplate.queryForObject("SELECT DATE_FORMAT(update_time,'%Y-%m-%d %H:%i:%s') FROM " + table
                + " WHERE id=?", String.class, id);
    }

    private BigDecimal walletBalance(Long id) {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, id);
    }

    private BigDecimal billAmount(Long id) {
        return jdbcTemplate.queryForObject("SELECT amount FROM bill WHERE id=?", BigDecimal.class, id);
    }

    private int billCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE ledger_id=?", Integer.class, userLedger1);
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
        String sql = new String(new ClassPathResource("mysql/ledger_reorder_it_schema.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return List.of(sql.split(";")).stream()
                .map(String::trim)
                .filter(statement -> !statement.isEmpty())
                .toList();
    }

    /**
     * 最小 Spring 测试上下文：真实 DataSource / MyBatis-Plus Mapper / 业务事务代理，
     * 不加载 Boot 自动配置、Redis、AI 或 Web 容器。
     * <p>仅在 {@code ledger-reorder-it} Profile 下注册（本类用 {@code @ActiveProfiles} 激活）：避免
     * {@code com.bitledger} 包扫描的普通 SpringApplication（如运维离线入口的嵌套启动）把它当作
     * 全局 dataSource，导致其它测试连到本 IT 的专用合成库。
     */
    @Configuration
    @Profile("ledger-reorder-it")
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
            // 复用生产同款公共字段填充：@TableField(fill=...) 字段始终参与 INSERT，缺少填充会写入 null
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
        TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
            return new TransactionTemplate(transactionManager);
        }

        @Bean
        LedgerService ledgerService(LedgerMapper ledgerMapper, WalletMapper walletMapper, BillMapper billMapper) {
            LedgerServiceImpl service = new LedgerServiceImpl();
            ReflectionTestUtils.setField(service, "ledgerMapper", ledgerMapper);
            ReflectionTestUtils.setField(service, "walletMapper", walletMapper);
            ReflectionTestUtils.setField(service, "billMapper", billMapper);
            return service;
        }
    }
}
