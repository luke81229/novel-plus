package com.java2nb.crawl.autoconfigure;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

/**
 * 主库 {@link JdbcTemplate}（bean 名 {@code jdbcTemplate}）。
 * <p>当 {@link XiaoshuoLegacyDataSourceAutoConfiguration} 注册了 {@code xiaoshuoLegacyJdbcTemplate} 时，
 * Spring Boot 的 {@code JdbcTemplateAutoConfiguration} 会因「已存在任意 {@link JdbcTemplate}」而不再创建主库实例，
 * 导致 {@code @Qualifier("jdbcTemplate")} 注入失败。此处显式补主库模板，且仍指向主 {@code dataSource}。</p>
 */
@AutoConfiguration
@AutoConfigureAfter({DataSourceAutoConfiguration.class, XiaoshuoLegacyDataSourceAutoConfiguration.class})
public class CrawlPrimaryJdbcTemplateAutoConfiguration {

    @Bean(name = "jdbcTemplate")
    @ConditionalOnMissingBean(name = "jdbcTemplate")
    public JdbcTemplate crawlPrimaryJdbcTemplate(@Qualifier("dataSource") DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }
}
