package com.java2nb.novel.xiaoshuo;

import com.google.common.util.concurrent.Striped;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.TaskScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.locks.Lock;
import java.util.function.Consumer;

/** 合并同一本书的提交通知，串行执行其后台同步和最终同步。 */
@Slf4j
final class CoalescingBookSyncScheduler {

    private final TaskScheduler scheduler;
    private final Duration mergeWindow;
    private final Consumer<Long> sync;
    private final ConcurrentMap<Long, PendingSync> pending = new ConcurrentHashMap<>();
    // 固定数量的锁避免书籍越多锁对象越多；持有锁期间只同步一本书。
    private final Striped<Lock> bookLocks = Striped.lock(256);

    CoalescingBookSyncScheduler(TaskScheduler scheduler, Duration mergeWindow, Consumer<Long> sync) {
        if (mergeWindow.isNegative() || mergeWindow.isZero()) {
            throw new IllegalArgumentException("mergeWindow must be positive");
        }
        this.scheduler = scheduler;
        this.mergeWindow = mergeWindow;
        this.sync = sync;
    }

    void schedule(Long bookId) {
        if (bookId == null) {
            return;
        }
        pending.compute(bookId, (id, current) -> {
            if (current != null) {
                current.revision++;
                return current;
            }
            PendingSync request = new PendingSync();
            request.future = scheduleAfterWindow(id, request);
            log.info("legacy: sync queued npBookId={} mergeWindowMs={}", id, mergeWindow.toMillis());
            return request;
        });
    }

    /** 阶段结束必须等本次同步成功；失败继续向调用者抛出，保留热榜断点。 */
    void syncNow(Long bookId) {
        if (bookId == null) {
            return;
        }
        Lock lock = bookLocks.get(bookId);
        lock.lock();
        try {
            PendingSync covered = pending.compute(bookId, (id, current) -> current);
            long revision = covered == null ? 0 : covered.revision;
            sync.accept(bookId);
            pending.computeIfPresent(bookId, (id, current) -> {
                // 只移除本次同步开始前已有的通知，期间新提交的章节仍须补同步。
                if (current == covered && current.revision == revision) {
                    current.future.cancel(false);
                    return null;
                }
                return current;
            });
        } finally {
            lock.unlock();
        }
    }

    private ScheduledFuture<?> scheduleAfterWindow(long bookId, PendingSync request) {
        Instant runAt = scheduler.getClock().instant().plus(mergeWindow);
        return scheduler.schedule(() -> runScheduled(bookId, request), runAt);
    }

    private void runScheduled(long bookId, PendingSync request) {
        Lock lock = bookLocks.get(bookId);
        lock.lock();
        try {
            // 最终同步可能已经取消此任务；已开始但仍在等锁的旧任务也要跳过。
            if (pending.compute(bookId, (id, current) -> current) != request) {
                return;
            }
            long revision = request.revision;
            try {
                sync.accept(bookId);
            } catch (Exception e) {
                log.error("legacy: xiaoshuodb sync failed npBookId={}", bookId, e);
            } finally {
                pending.computeIfPresent(bookId, (id, current) -> {
                    if (current != request) {
                        return current;
                    }
                    if (current.revision == revision) {
                        return null;
                    }
                    try {
                        // 再多提交通知也只保留一个补同步任务，不占线程休眠。
                        current.future = scheduleAfterWindow(id, current);
                        log.debug("legacy: follow-up queued npBookId={}", id);
                        return current;
                    } catch (Exception e) {
                        log.error("legacy: cannot schedule follow-up npBookId={}", id, e);
                        return null;
                    }
                });
            }
        } finally {
            lock.unlock();
        }
    }

    private static final class PendingSync {
        // 写入均在同一 key 的 compute 内；volatile 供同步线程读取版本。
        private volatile long revision = 1;
        private ScheduledFuture<?> future;
    }
}
