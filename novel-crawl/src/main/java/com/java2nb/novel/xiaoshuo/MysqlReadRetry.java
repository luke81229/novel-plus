package com.java2nb.novel.xiaoshuo;

import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.util.function.Supplier;

/** 仅对事务外的只读操作重试连接故障；写入或事务中的操作不能直接重放。 */
@Slf4j
final class MysqlReadRetry {

    private static final int MAX_ATTEMPTS = 3;

    private MysqlReadRetry() {
    }

    static <T> T execute(String operation, long npBookId, Supplier<T> read) {
        for (int attempt = 1; ; attempt++) {
            try {
                return read.get();
            } catch (RuntimeException e) {
                if (attempt >= MAX_ATTEMPTS || Thread.currentThread().isInterrupted()
                    || TransactionSynchronizationManager.isActualTransactionActive() || !isConnectionFailure(e)) {
                    throw e;
                }
                // Mapper 调用已经关闭本次 SqlSession；下一次调用可从物理池重新借连接。
                log.warn("legacy: {} connection failed npBookId={}, retry {}/{}", operation, npBookId,
                    attempt + 1, MAX_ATTEMPTS);
            }
        }
    }

    static boolean isConnectionFailure(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTransientConnectionException || cause instanceof SQLRecoverableException) {
                return true;
            }
            if (cause instanceof SQLException sql && sql.getSQLState() != null
                && sql.getSQLState().startsWith("08")) {
                return true;
            }
        }
        return false;
    }
}
