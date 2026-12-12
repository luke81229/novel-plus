package com.java2nb.novel.xiaoshuo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class MysqlReadRetryTest {

    @AfterEach
    void clearTransaction() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void retriesBrokenConnectionsAndReturnsRecoveredRead() {
        AtomicInteger attempts = new AtomicInteger();
        String result = MysqlReadRetry.execute("chapters", 1L, () -> {
            if (attempts.incrementAndGet() < 3) {
                throw connectionFailure();
            }
            return "recovered";
        });
        assertEquals("recovered", result);
        assertEquals(3, attempts.get());
    }

    @Test
    void stopsAfterThreeConnectionFailures() {
        AtomicInteger attempts = new AtomicInteger();
        RuntimeException failure = connectionFailure();
        assertSame(failure, assertThrows(RuntimeException.class, () ->
            MysqlReadRetry.execute("chapters", 1L, () -> {
                attempts.incrementAndGet();
                throw failure;
            })));
        assertEquals(3, attempts.get());
    }

    @Test
    void doesNotRetrySqlErrorsUnrelatedToConnections() {
        AtomicInteger attempts = new AtomicInteger();
        RuntimeException failure = new DataAccessResourceFailureException("bad SQL", new SQLException("syntax", "42000"));
        assertSame(failure, assertThrows(RuntimeException.class, () ->
            MysqlReadRetry.execute("chapters", 1L, () -> {
                attempts.incrementAndGet();
                throw failure;
            })));
        assertEquals(1, attempts.get());
    }

    @Test
    void doesNotReuseFailedTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        AtomicInteger attempts = new AtomicInteger();
        assertThrows(RuntimeException.class, () -> MysqlReadRetry.execute("chapters", 1L, () -> {
            attempts.incrementAndGet();
            throw connectionFailure();
        }));
        assertEquals(1, attempts.get());
    }

    private RuntimeException connectionFailure() {
        return new DataAccessResourceFailureException("read failed", new SQLException("link failure", "08S01"));
    }
}
