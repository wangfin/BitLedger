package com.bitledgerit;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.bitledger.mapper.BillMapper;
import com.bitledger.mapper.BillTagMapper;
import com.bitledger.mapper.CategoryMapper;
import com.bitledger.mapper.LedgerMapper;
import com.bitledger.mapper.StatsMapper;
import com.bitledger.mapper.TagMapper;
import com.bitledger.mapper.WalletMapper;
import com.bitledger.service.BillAttachmentService;
import com.bitledger.service.BillService;
import com.bitledger.service.BudgetService;
import com.bitledger.service.LedgerService;
import com.bitledger.service.StatsService;
import com.bitledger.service.impl.BillServiceImpl;
import com.bitledger.service.impl.LedgerServiceImpl;
import com.bitledger.service.impl.StatsServiceImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mockito.Mockito;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;

/**
 * 多账本日历范围 MySQL 集成测试专用最小上下文（放在 com.bitledger 包外，避免被业务应用组件扫描）。
 * <p>真实 DataSource / MyBatis-Plus Mapper / 业务事务代理；不加载 Boot 自动配置、Redis、AI 或 Web 容器。
 */
@Configuration
@MapperScan("com.bitledger.mapper")
@EnableTransactionManagement
public class CalendarScopeMysqlItConfig {

    /**
     * 专用合成库名，固定且不与业务库共用。
     */
    private static final String SCHEMA = "bitledger_calendar_scope_it";

    /**
     * 缺省只接受显式回环字面量。
     */
    private static final String DEFAULT_HOST = "127.0.0.1";

    /**
     * 项目既有合成测试实例端口（非默认 3306）。
     */
    private static final int DEFAULT_PORT = 3317;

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
        return Mockito.mock(BudgetService.class);
    }

    @Bean
    BillAttachmentService billAttachmentService() {
        return Mockito.mock(BillAttachmentService.class);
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

    @Bean
    BillService billService(BillMapper billMapper, WalletMapper walletMapper, CategoryMapper categoryMapper,
                            BillTagMapper billTagMapper, TagMapper tagMapper, LedgerService ledgerService) {
        BillServiceImpl service = new BillServiceImpl();
        ReflectionTestUtils.setField(service, "billMapper", billMapper);
        ReflectionTestUtils.setField(service, "walletMapper", walletMapper);
        ReflectionTestUtils.setField(service, "categoryMapper", categoryMapper);
        ReflectionTestUtils.setField(service, "billTagMapper", billTagMapper);
        ReflectionTestUtils.setField(service, "tagMapper", tagMapper);
        ReflectionTestUtils.setField(service, "ledgerService", ledgerService);
        return service;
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

    private static String schemaUrl(String host, int port) {
        return "jdbc:mysql://" + host + ":" + port + "/" + SCHEMA
                + "?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai"
                + "&useSSL=false&allowPublicKeyRetrieval=true";
    }
}
