package com.java2nb.crawl.autoconfigure;

import com.java2nb.novel.xiaoshuo.XiaoshuodbSyncProperties;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;

/**
 * 老库独立数据源。放在 {@code com.java2nb.crawl} 下，避免被 {@code com.java2nb.novel} 组件扫描提前注册；
 * 通过 {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports}
 * 在 {@link DataSourceAutoConfiguration} 之后装配，防止抢占主 {@link DataSource}。
 */
@AutoConfiguration
@AutoConfigureAfter(DataSourceAutoConfiguration.class)
@ConditionalOnProperty(prefix = "xiaoshuodb.sync", name = "enabled", havingValue = "true")
public class XiaoshuoLegacyDataSourceAutoConfiguration {

    @Bean(name = "xiaoshuoLegacyDataSource")
    public DataSource xiaoshuoLegacyDataSource(XiaoshuodbSyncProperties properties) {
        XiaoshuodbSyncProperties.Datasource ds = properties.getDatasource();
        XiaoshuodbSyncProperties.Pool pool = ds.getPool();
        HikariDataSource hikari = new HikariDataSource();
        hikari.setJdbcUrl(HikariResilienceConfigurer.withMysqlResilienceParams(ds.getUrl()));
        hikari.setUsername(ds.getUsername());
        hikari.setPassword(ds.getPassword());
        hikari.setDriverClassName(ds.getDriverClassName());
        hikari.setPoolName("xiaoshuo-legacy-pool");
        HikariResilienceConfigurer.apply(hikari, pool.getMaximumPoolSize(), pool.getMinimumIdle(),
            pool.getConnectionTimeoutMs(), pool.getMaxLifetimeMs(), pool.getKeepaliveTimeMs(),
            pool.getIdleTimeoutMs());
        return hikari;
    }

    @Bean(name = "xiaoshuoLegacyJdbcTemplate")
    public JdbcTemplate xiaoshuoLegacyJdbcTemplate(
        @Qualifier("xiaoshuoLegacyDataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean(name = "xiaoshuoLegacyTxManager")
    public PlatformTransactionManager xiaoshuoLegacyTxManager(
        @Qualifier("xiaoshuoLegacyDataSource") DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean(name = "xiaoshuoLegacyTransactionTemplate")
    public TransactionTemplate xiaoshuoLegacyTransactionTemplate(
        @Qualifier("xiaoshuoLegacyTxManager") PlatformTransactionManager txManager) {
        return new TransactionTemplate(txManager);
    }

    @Bean(name = "xiaoshuoLegacySyncScheduler")
    public ThreadPoolTaskScheduler xiaoshuoLegacySyncScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("xiaoshuo-legacy-sync-");
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.setAwaitTerminationSeconds(30);
        scheduler.initialize();
        return scheduler;
    }

    /** 老站访问量驱动、源站 POST 搜索入库 novel_plus（单线程顺序执行）。 */
    @Bean(name = "xiaoshuoHotIngestExecutor")
    public ThreadPoolTaskExecutor xiaoshuoHotIngestExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(1);
        ex.setMaxPoolSize(1);
        ex.setQueueCapacity(100);
        ex.setThreadNamePrefix("xiaoshuo-hot-ingest-");
        ex.initialize();
        return ex;
    }
}
