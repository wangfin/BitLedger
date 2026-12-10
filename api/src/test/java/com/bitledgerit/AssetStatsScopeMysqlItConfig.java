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
import com.bitledger.service.WalletService;
import com.bitledger.service.impl.BillServiceImpl;
import com.bitledger.service.impl.LedgerServiceImpl;
import com.bitledger.service.impl.StatsServiceImpl;
import com.bitledger.service.impl.WalletServiceImpl;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mockito.Mockito;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.config.BeanPostProcessor;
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
 * 多账本资产/统计范围 MySQL 集成测试专用最小上下文（放在 com.bitledger 包外，避免被业务组件扫描）。
 */
@Configuration
@MapperScan("com.bitledger.mapper")
@EnableTransactionManagement
public class AssetStatsScopeMysqlItConfig {

    private static final String SCHEMA = "bitledger_asset_stats_scope_it";
    private static final String DEFAULT_HOST = "127.0.0.1";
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

    /**
     * 在 @Resource 注入前包装 Mapper bean，确保 service 持有的是可暂停代理（而不是原 mapper）。
     */
    @Bean
    static BeanPostProcessor pausingMapperPostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof StatsMapper) {
                    return PausingMapperProxy.wrap(StatsMapper.class, (StatsMapper) bean);
                }
                if (bean instanceof BillMapper) {
                    return PausingMapperProxy.wrap(BillMapper.class, (BillMapper) bean);
                }
                return bean;
            }
        };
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
    WalletService walletService(WalletMapper walletMapper, BillMapper billMapper, LedgerService ledgerService) {
        WalletServiceImpl service = new WalletServiceImpl();
        ReflectionTestUtils.setField(service, "walletMapper", walletMapper);
        ReflectionTestUtils.setField(service, "billMapper", billMapper);
        ReflectionTestUtils.setField(service, "ledgerService", ledgerService);
        return service;
    }

    @Bean
    StatsService statsService(StatsMapper statsMapper, LedgerService ledgerService, BudgetService budgetService) {
        StatsServiceImpl service = new StatsServiceImpl();
        ReflectionTestUtils.setField(service, "statsMapper", statsMapper);
        ReflectionTestUtils.setField(service, "ledgerService", ledgerService);
        ReflectionTestUtils.setField(service, "budgetService", budgetService);
        return service;
    }

    @Bean
    BillService billService(BillMapper billMapper, WalletMapper walletMapper, CategoryMapper categoryMapper,
                            BillTagMapper billTagMapper, TagMapper tagMapper, LedgerService ledgerService,
                            BillAttachmentService billAttachmentService) {
        BillServiceImpl service = new BillServiceImpl();
        ReflectionTestUtils.setField(service, "billMapper", billMapper);
        ReflectionTestUtils.setField(service, "walletMapper", walletMapper);
        ReflectionTestUtils.setField(service, "categoryMapper", categoryMapper);
        ReflectionTestUtils.setField(service, "billTagMapper", billTagMapper);
        ReflectionTestUtils.setField(service, "tagMapper", tagMapper);
        ReflectionTestUtils.setField(service, "ledgerService", ledgerService);
        ReflectionTestUtils.setField(service, "billAttachmentService", billAttachmentService);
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
