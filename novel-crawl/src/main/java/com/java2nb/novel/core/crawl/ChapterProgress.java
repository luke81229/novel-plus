package com.java2nb.novel.core.crawl;

/** 每本书一次采集任务独享。重连时用重新读取的目录数校准，避免重复计算覆盖写或提交结果不明的章节。 */
public final class ChapterProgress {
    private int original = -1;
    private int retries;
    private int lastReported;

    public void retry() {
        retries++;
    }

    void startScan(int existing) {
        lastReported = 0;
        if (original < 0) {
            original = existing;
        }
    }

    String report(int indexNum, int current, int committed, int placeholders) {
        int delta = committed - lastReported;
        lastReported = committed;
        return "已处理至indexNum=" + indexNum + " 距上次日志提交=" + delta + " "
            + summary(current, committed, placeholders);
    }

    String summary(int current, int committed, int placeholders) {
        return "原有章节=" + original + " 当前已入库=" + current + " 累计新增=" + (current - original)
            + " 本轮扫描累计提交=" + committed + " 本次遇到占位=" + placeholders + " 重试次数=" + retries;
    }
}
