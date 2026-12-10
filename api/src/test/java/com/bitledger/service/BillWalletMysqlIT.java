package com.bitledger.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.bitledger.enums.ErrorCodeConstants;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.pojo.bo.BillBO;
import com.bitledger.service.impl.BillServiceImpl;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.context.annotation.Profile;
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
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 非 MCP 的账单-钱包真实 MySQL 样板（默认 127.0.0.1:3318 / 合成库 bitledger_bill_wallet_it）。
 * <p>仅在显式 {@code -Dbitledger.it.mysql=true} 且提供专用回环实例时运行；默认 surefire 不匹配 *IT，
 * 不会触库。本类使用实际 {@link BillServiceImpl}/{@link LedgerServiceImpl} 事务代理、真实 MyBatis-Plus
 * Mapper 与 {@link DataSourceTransactionManager}，覆盖：业务提交后的账单/余额外查、外层事务受控失败
 * 后账单与余额均无残留、失败后正常重试只落一次、同一原支出并发退款只加回一次。
 * <p>不启动完整 Spring Boot（无 Redis/AI/凭据/Web 容器），也不访问任何既有账本库。
 */
@EnabledIfSystemProperty(named = "bitledger.it.mysql", matches = "true",
        disabledReason = "需显式 -Dbitledger.it.mysql=true 并启动专用回环 MySQL（默认端口 3318）")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = BillWalletMysqlIT.ItConfig.class)
@ActiveProfiles("bill-wallet-it")
class BillWalletMysqlIT {

    /** 专用合成库名，固定且不与业务库共用。 */
    private static final String SCHEMA = "bitledger_bill_wallet_it";
    /** 缺省只接受显式回环字面量。 */
    private static final String DEFAULT_HOST = "127.0.0.1";
    /** 本轮独立实例的专用端口（不复用 3306/既有 3317 实例）。 */
    private static final int DEFAULT_PORT = 3318;
    /** 合成用户编号（无真实 system_user 依赖）。 */
    private static final long USER_ID = 900_001L;
    /** 合成初始余额。 */
    private static final BigDecimal INITIAL_BALANCE = new BigDecimal("1000.00");

    @Autowired
    private BillService billService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private String suffix;
    private Long ledgerId;
    private Long walletId;
    private Long categoryId;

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
        suffix = UUID.randomUUID().toString().substring(0, 8);
        jdbcTemplate.update("INSERT INTO ledger(user_id,name,remark,sort,status) VALUES(?,?,?,?,?)",
                USER_ID, "it-ledger-" + suffix, "", 0, 0);
        ledgerId = jdbcTemplate.queryForObject(
                "SELECT id FROM ledger WHERE user_id=? AND name=?", Long.class, USER_ID, "it-ledger-" + suffix);
        jdbcTemplate.update("INSERT INTO wallet(ledger_id,name,balance,currency,type,`group`,status) VALUES(?,?,?,?,?,?,?)",
                ledgerId, "it-wallet-" + suffix, INITIAL_BALANCE, "CNY", 11, 1, 0);
        walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallet WHERE ledger_id=? AND name=?", Long.class, ledgerId, "it-wallet-" + suffix);
        jdbcTemplate.update("INSERT INTO category(ledger_id,parent_id,name,type,status) VALUES(?,?,?,?,?)",
                0L, 0L, "it-expense-" + suffix, 1, 0);
        categoryId = jdbcTemplate.queryForObject(
                "SELECT id FROM category WHERE ledger_id=0 AND name=?", Long.class, "it-expense-" + suffix);
        LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_user_" + suffix));
    }

    @AfterEach
    void tearDown() {
        LoginUserContext.clear();
        // 只清理本轮合成数据，不触碰同库其它行或其它库
        if (ledgerId != null) {
            jdbcTemplate.update("DELETE FROM bill WHERE ledger_id=?", ledgerId);
            jdbcTemplate.update("DELETE FROM wallet WHERE ledger_id=?", ledgerId);
            jdbcTemplate.update("DELETE FROM ledger WHERE id=?", ledgerId);
        }
        if (categoryId != null) {
            jdbcTemplate.update("DELETE FROM category WHERE id=?", categoryId);
        }
    }

    @Test
    void failedOuterTransactionRollsBackBillAndBalanceThenRetryLandsOnce() {
        String remark = "it-tx-" + suffix;
        assertEquals(0, billCount());
        assertEquals(0, INITIAL_BALANCE.compareTo(walletBalance()));

        // 外层既有事务中调用真实服务：账单与余额都已改动后注入受控异常，整笔事务必须回滚
        assertThrows(ControlledFailure.class, () -> transactionTemplate.execute(status -> {
            Long billId = billService.createBill(expense(remark, "25.00"));
            assertNotNull(billId);
            // 同一事务连接内可见：账单已插入、钱包已扣减
            assertEquals(1, billCount());
            assertEquals(0, new BigDecimal("975.00").compareTo(walletBalance()));
            throw new ControlledFailure();
        }));

        // 事务外重新查询：账单与余额均无残留
        assertEquals(0, billCount());
        assertEquals(0, INITIAL_BALANCE.compareTo(walletBalance()));

        // 失败后正常重试：只落一笔账单、只扣一次余额
        Long billId = billService.createBill(expense(remark, "25.00"));
        assertEquals(1, billCount());
        assertEquals(0, new BigDecimal("975.00").compareTo(walletBalance()));
        var row = jdbcTemplate.queryForMap(
                "SELECT ledger_id,wallet_id,category_id,type,amount,remark FROM bill WHERE id=?", billId);
        assertEquals(ledgerId, ((Number) row.get("ledger_id")).longValue());
        assertEquals(walletId, ((Number) row.get("wallet_id")).longValue());
        assertEquals(categoryId, ((Number) row.get("category_id")).longValue());
        assertEquals(1, ((Number) row.get("type")).intValue());
        assertEquals(0, new BigDecimal("25.00").compareTo((BigDecimal) row.get("amount")));
        assertEquals(remark, row.get("remark"));
    }

    @Test
    @Timeout(120)
    void concurrentRefundOfSameExpenseCreditsOnceAndKeepsOriginalExpense() throws Exception {
        Long expenseId = billService.createBill(expense("it-refund-" + suffix, "40.00"));
        assertEquals(0, new BigDecimal("960.00").compareTo(walletBalance()));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Callable<Object> refundOnce = () -> {
                // 两个线程各自模拟独立请求的登录上下文，结束即清理
                LoginUserContext.set(new LoginUserContext.LoginUser(USER_ID, "it_user_" + suffix));
                try {
                    ready.countDown();
                    if (!go.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("并发退款起点等待超时");
                    }
                    try {
                        return billService.refundBill(expenseId);
                    } catch (ServiceException e) {
                        return e;
                    }
                } finally {
                    LoginUserContext.clear();
                }
            };
            Future<Object> first = pool.submit(refundOnce);
            Future<Object> second = pool.submit(refundOnce);
            assertTrue(ready.await(10, TimeUnit.SECONDS), "两个退款线程应同时就绪");
            go.countDown();

            int refunded = 0;
            int alreadyExists = 0;
            for (Object result : List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS))) {
                if (result instanceof Long) {
                    refunded++;
                } else if (result instanceof ServiceException ex
                        && ex.getCode() == ErrorCodeConstants.REFUND_ALREADY_EXISTS.getCode()) {
                    alreadyExists++;
                }
            }
            // 单次退款成功 + 1 次预期 REFUND_ALREADY_EXISTS
            assertEquals(1, refunded);
            assertEquals(1, alreadyExists);
        } finally {
            pool.shutdownNow();
        }

        // 余额只加回一次；退款仅一条；原支出仍在
        assertEquals(0, INITIAL_BALANCE.compareTo(walletBalance()));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE ledger_id=? AND type=7 AND deleted=0", Integer.class, ledgerId));
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bill WHERE id=? AND deleted=0", Integer.class, expenseId));
    }

    private BillBO expense(String remark, String amount) {
        BillBO bo = new BillBO();
        bo.setLedgerId(ledgerId);
        bo.setWalletId(walletId);
        bo.setFromWalletId(0L);
        bo.setCategoryId(categoryId);
        bo.setType(1);
        bo.setAmount(new BigDecimal(amount));
        bo.setBillTime(LocalDateTime.now().withNano(0));
        bo.setRemark(remark);
        bo.setExcludeFromBudget(0);
        bo.setExcludeFromStat(0);
        bo.setSourceType(1);
        return bo;
    }

    private int billCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bill WHERE ledger_id=?", Integer.class, ledgerId);
    }

    private BigDecimal walletBalance() {
        return jdbcTemplate.queryForObject("SELECT balance FROM wallet WHERE id=?", BigDecimal.class, walletId);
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
        String sql = new String(new ClassPathResource("mysql/bill_wallet_it_schema.sql")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return List.of(sql.split(";")).stream()
                .map(String::trim)
                .filter(statement -> !statement.isEmpty())
                .toList();
    }

    /** 受控事务失败标记（仅本测试内部使用）。 */
    private static final class ControlledFailure extends RuntimeException {
        private ControlledFailure() {
            super("controlled transaction failure");
        }
    }

    /**
     * 最小 Spring 测试上下文：真实 DataSource / MyBatis-Plus Mapper / 业务事务代理，
     * 不加载 Boot 自动配置、Redis、AI 或 Web 容器。
     * <p>仅在 {@code bill-wallet-it} Profile 下注册（本类用 {@code @ActiveProfiles} 激活）：避免
     * {@code com.bitledger} 包扫描（如运维离线入口测试的普通 SpringApplication、其它完整
     * Spring Boot IT）把它当作全局 dataSource 配置，与已发谱系内其它 IT 的 ItConfig 冲突。
     */
    @Configuration
    @Profile("bill-wallet-it")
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
            factory.setMapperLocations(new ClassPathResource("mapper/BillMapper.xml"));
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
        BillAttachmentService billAttachmentService() {
            // 本样板只走创建/退款路径；附件服务仅用于满足 @Resource 注入，不参与任何断言
            return org.mockito.Mockito.mock(BillAttachmentService.class);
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
        BillService billService(BillMapper billMapper, WalletMapper walletMapper,
                                CategoryMapper categoryMapper, LedgerService ledgerService) {
            BillServiceImpl service = new BillServiceImpl();
            ReflectionTestUtils.setField(service, "billMapper", billMapper);
            ReflectionTestUtils.setField(service, "walletMapper", walletMapper);
            ReflectionTestUtils.setField(service, "categoryMapper", categoryMapper);
            ReflectionTestUtils.setField(service, "ledgerService", ledgerService);
            // 本样板只走创建/退款路径，不涉及标签与附件；未注入的字段在这些路径不会被访问
            return service;
        }
    }
}
