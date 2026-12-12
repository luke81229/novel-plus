package com.java2nb.crawl.autoconfigure;

import com.zaxxer.hikari.HikariDataSource;

/**
 * 远程 MySQL 长连接保活：避免 idle 被服务端/防火墙掐断后出现 Communications link failure。
 */
final class HikariResilienceConfigurer {

    /** 须小于 MySQL {@code wait_timeout}（常见 28800s）。 */
    static final long DEFAULT_MAX_LIFETIME_MS = 600_000L;
    /** 定期 ping idle 连接，HikariCP 4+。 */
    static final long DEFAULT_KEEPALIVE_TIME_MS = 60_000L;
    static final long DEFAULT_IDLE_TIMEOUT_MS = 120_000L;
    static final long DEFAULT_CONNECTION_TIMEOUT_MS = 30_000L;

    private HikariResilienceConfigurer() {
    }

    static void apply(HikariDataSource hikari, int maximumPoolSize, int minimumIdle) {
        apply(hikari, maximumPoolSize, minimumIdle, DEFAULT_CONNECTION_TIMEOUT_MS, DEFAULT_MAX_LIFETIME_MS,
            DEFAULT_KEEPALIVE_TIME_MS, DEFAULT_IDLE_TIMEOUT_MS);
    }

    static void apply(HikariDataSource hikari, int maximumPoolSize, int minimumIdle, long connectionTimeoutMs,
        long maxLifetimeMs, long keepaliveTimeMs, long idleTimeoutMs) {
        hikari.setMaximumPoolSize(maximumPoolSize);
        hikari.setMinimumIdle(minimumIdle);
        hikari.setConnectionTimeout(connectionTimeoutMs);
        hikari.setMaxLifetime(maxLifetimeMs);
        hikari.setKeepaliveTime(keepaliveTimeMs);
        hikari.setIdleTimeout(idleTimeoutMs);
    }

    static String withMysqlResilienceParams(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            return jdbcUrl;
        }
        StringBuilder sb = new StringBuilder(jdbcUrl);
        appendParamIfMissing(sb, "tcpKeepAlive", "true");
        appendParamIfMissing(sb, "connectTimeout", "10000");
        appendParamIfMissing(sb, "socketTimeout", "60000");
        return sb.toString();
    }

    private static void appendParamIfMissing(StringBuilder url, String name, String value) {
        if (url.indexOf(name + "=") >= 0) {
            return;
        }
        url.append(url.indexOf("?") >= 0 ? '&' : '?').append(name).append('=').append(value);
    }
}
