package com.java2nb.novel.xiaoshuo;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.TaskScheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CoalescingBookSyncSchedulerTest {

    @Test
    void thousandCommitsWithinWindowProduceOneSync() {
        Fixture f = new Fixture();
        for (int i = 0; i < 1000; i++) f.coalescer.schedule(1L);
        assertEquals(1, f.tasks.size());
        assertEquals(f.now.plusSeconds(30), f.tasks.get(0).runAt());
        f.run(0);
        assertEquals(1, f.calls.get());
        f.coalescer.schedule(1L);
        assertEquals(2, f.tasks.size());
        f.run(1);
        assertEquals(2, f.calls.get());
    }

    @Test
    void commitsDuringSyncProduceOnlyOneFollowup() {
        Fixture f = new Fixture();
        f.onSync = id -> {
            if (f.calls.get() == 1) {
                for (int i = 0; i < 1000; i++) f.coalescer.schedule(id);
            }
        };
        f.coalescer.schedule(1L);
        f.run(0);
        assertEquals(2, f.tasks.size());
        f.run(1);
        assertEquals(2, f.calls.get());
        assertEquals(2, f.tasks.size());
        // 已处理的旧任务即使又进入回调，也不能再同步一次。
        f.run(0);
        assertEquals(2, f.calls.get());
    }

    @Test
    void finalSyncCancelsCoveredQueuedWork() {
        Fixture f = new Fixture();
        f.coalescer.schedule(1L);
        f.coalescer.syncNow(1L);
        verify(f.tasks.get(0).future()).cancel(false);
        f.run(0);
        assertEquals(1, f.calls.get());
    }

    @Test
    void finalSyncKeepsNotificationsArrivingWhileItRuns() {
        Fixture f = new Fixture();
        f.onSync = id -> { if (f.calls.get() == 1) f.coalescer.schedule(id); };
        f.coalescer.schedule(1L);
        f.coalescer.syncNow(1L);
        verify(f.tasks.get(0).future(), never()).cancel(anyBoolean());
        f.run(0);
        assertEquals(2, f.calls.get());
    }

    @Test
    void firstNotificationDuringFinalSyncIsAlsoKept() {
        Fixture f = new Fixture();
        f.onSync = id -> { if (f.calls.get() == 1) f.coalescer.schedule(id); };
        f.coalescer.syncNow(1L);
        assertEquals(1, f.tasks.size());
        f.run(0);
        assertEquals(2, f.calls.get());
    }

    @Test
    void failedFinalSyncPropagatesAndKeepsQueuedWork() {
        Fixture f = new Fixture();
        RuntimeException failure = new IllegalStateException("database unavailable");
        f.onSync = id -> { if (f.calls.get() == 1) throw failure; };
        f.coalescer.schedule(1L);
        assertSame(failure, assertThrows(RuntimeException.class, () -> f.coalescer.syncNow(1L)));
        verify(f.tasks.get(0).future(), never()).cancel(anyBoolean());
        f.run(0);
        assertEquals(2, f.calls.get());
    }

    @Test
    void failedBackgroundSyncAllowsLaterNotifications() {
        Fixture f = new Fixture();
        f.onSync = id -> { if (f.calls.get() == 1) throw new IllegalStateException("database unavailable"); };
        f.coalescer.schedule(1L);
        f.run(0);
        f.coalescer.schedule(1L);
        assertEquals(2, f.tasks.size());
        f.run(1);
        assertEquals(2, f.calls.get());
    }

    @Test
    void booksHaveIndependentPendingTasks() {
        Fixture f = new Fixture();
        List<Long> synced = new CopyOnWriteArrayList<>();
        f.onSync = synced::add;
        f.coalescer.schedule(1L);
        f.coalescer.schedule(2L);
        f.coalescer.schedule(1L);
        assertEquals(2, f.tasks.size());
        f.run(0);
        f.run(1);
        assertEquals(List.of(1L, 2L), synced);
    }

    @Test
    void rejectedSchedulingDoesNotLeaveBookStuck() {
        Fixture f = new Fixture();
        f.rejectNext.set(true);
        assertThrows(RejectedExecutionException.class, () -> f.coalescer.schedule(1L));
        f.coalescer.schedule(1L);
        assertEquals(1, f.tasks.size());
        f.run(0);
        assertEquals(1, f.calls.get());
    }

    @Test
    void rejectedFollowupDoesNotLeaveBookStuck() {
        Fixture f = new Fixture();
        f.onSync = id -> {
            if (f.calls.get() == 1) {
                f.coalescer.schedule(id);
                f.rejectNext.set(true);
            }
        };
        f.coalescer.schedule(1L);
        f.run(0);
        f.coalescer.schedule(1L);
        assertEquals(2, f.tasks.size());
        f.run(1);
        assertEquals(2, f.calls.get());
    }

    @Test
    void waitingBackgroundTaskSkipsWorkCoveredByFinalSync() throws Exception {
        Fixture f = new Fixture();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        f.onSync = id -> {
            entered.countDown();
            try {
                if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("sync was not released");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        };
        f.coalescer.schedule(1L);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var finalSync = executor.submit(() -> f.coalescer.syncNow(1L));
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            CountDownLatch backgroundEntered = new CountDownLatch(1);
            var background = executor.submit(() -> { backgroundEntered.countDown(); f.run(0); });
            assertTrue(backgroundEntered.await(2, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> background.get(100, TimeUnit.MILLISECONDS));
            assertEquals(1, f.calls.get());
            release.countDown();
            finalSync.get(2, TimeUnit.SECONDS);
            background.get(2, TimeUnit.SECONDS);
            assertEquals(1, f.calls.get());
        } finally {
            release.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    private static final class Fixture {
        final Instant now = Instant.parse("2026-12-12T15:00:00Z");
        final List<ScheduledTask> tasks = new CopyOnWriteArrayList<>();
        final AtomicBoolean rejectNext = new AtomicBoolean();
        final AtomicInteger calls = new AtomicInteger();
        Consumer<Long> onSync = id -> { };
        final CoalescingBookSyncScheduler coalescer;

        Fixture() {
            TaskScheduler scheduler = mock(TaskScheduler.class);
            when(scheduler.getClock()).thenReturn(Clock.fixed(now, ZoneOffset.UTC));
            when(scheduler.schedule(any(Runnable.class), any(Instant.class))).thenAnswer(call -> {
                if (rejectNext.getAndSet(false)) throw new RejectedExecutionException("scheduler unavailable");
                ScheduledFuture<?> future = mock(ScheduledFuture.class);
                tasks.add(new ScheduledTask(call.getArgument(0), call.getArgument(1), future));
                return future;
            });
            coalescer = new CoalescingBookSyncScheduler(scheduler, Duration.ofSeconds(30), id -> {
                calls.incrementAndGet();
                onSync.accept(id);
            });
        }

        void run(int index) {
            tasks.get(index).command().run();
        }
    }

    private record ScheduledTask(Runnable command, Instant runAt, ScheduledFuture<?> future) {
    }
}
