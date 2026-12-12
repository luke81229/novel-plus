package com.java2nb.crawl.autoconfigure;

import org.springframework.boot.actuate.autoconfigure.jdbc.DataSourceHealthContributorAutoConfiguration;
import org.springframework.boot.actuate.health.CompositeHealthContributor;
import org.springframework.boot.actuate.health.HealthContributor;
import org.springframework.boot.actuate.jdbc.DataSourceHealthIndicator;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 开启老库同步时会多一个 {@code xiaoshuoLegacyDataSource}，Actuator 默认会对<strong>每个</strong>
 * {@link DataSource} 做 {@code db} 健康检查；老库网络偶发不可达会拖慢 /actuator/health（数十秒）。
 * <p>
 * 在 {@link DataSourceHealthContributorAutoConfiguration} 之前注册同名 {@code dbHealthContributor}，
 * 仅对主库等数据源做检查，排除 {@code xiaoshuoLegacyDataSource}。
 */
@AutoConfiguration
@AutoConfigureAfter(DataSourceAutoConfiguration.class)
@AutoConfigureBefore(DataSourceHealthContributorAutoConfiguration.class)
@ConditionalOnClass(HealthContributor.class)
@ConditionalOnProperty(prefix = "xiaoshuodb.sync", name = "enabled", havingValue = "true")
public class CrawlDbHealthContributorAutoConfiguration {

    private static final String LEGACY_DS_BEAN_NAME = "xiaoshuoLegacyDataSource";

    @Bean(name = "dbHealthContributor")
    public HealthContributor crawlDbHealthContributor(Map<String, DataSource> dataSources) {
        Map<String, DataSource> filtered = dataSources.entrySet().stream()
            .filter(e -> !LEGACY_DS_BEAN_NAME.equals(e.getKey()))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
        if (filtered.isEmpty()) {
            return CompositeHealthContributor.fromMap(dataSources,
                ds -> new DataSourceHealthIndicator(ds, null));
        }
        if (filtered.size() == 1) {
            return new DataSourceHealthIndicator(filtered.values().iterator().next(), null);
        }
        return CompositeHealthContributor.fromMap(filtered, ds -> new DataSourceHealthIndicator(ds, null));
    }
}
