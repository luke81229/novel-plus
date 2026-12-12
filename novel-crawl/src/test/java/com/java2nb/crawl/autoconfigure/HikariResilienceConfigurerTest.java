package com.java2nb.crawl.autoconfigure;

import com.java2nb.novel.xiaoshuo.XiaoshuodbSyncProperties;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HikariResilienceConfigurerTest {

    @Test
    void legacyPoolUsesMinuteKeepaliveAndKeepsJdbcOverrides() {
        var properties = new XiaoshuodbSyncProperties();
        properties.getDatasource().setUrl("jdbc:mysql://127.0.0.1:3306/test?socketTimeout=20000");
        try (var pool = (HikariDataSource)new XiaoshuoLegacyDataSourceAutoConfiguration().xiaoshuoLegacyDataSource(properties)) {
            pool.validate();
            assertEquals(60_000L, pool.getKeepaliveTime());
            assertEquals(600_000L, pool.getMaxLifetime());
            assertEquals(120_000L, pool.getIdleTimeout());
            assertEquals(HikariResilienceConfigurer.DEFAULT_KEEPALIVE_TIME_MS, pool.getKeepaliveTime());
            assertTrue(pool.getJdbcUrl().contains("socketTimeout=20000"));
            assertFalse(pool.getJdbcUrl().contains("socketTimeout=60000"));
            assertTrue(pool.getJdbcUrl().contains("tcpKeepAlive=true"));
            assertNull(pool.getHikariPoolMXBean());
        }
    }
}
