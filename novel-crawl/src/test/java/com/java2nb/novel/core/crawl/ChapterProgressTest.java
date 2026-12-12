package com.java2nb.novel.core.crawl;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChapterProgressTest {
    @Test
    void retryKeepsBaselineAndReportsChangesBetweenLogLines() {
        var progress = new ChapterProgress();
        progress.startScan(1770);
        progress.report(1801, 1802, 32, 0);
        progress.retry();
        progress.startScan(1802);
        assertTrue(progress.report(1802, 1803, 1, 0).contains("距上次日志提交=1 "));
        progress.report(1917, 1918, 116, 0);
        assertEquals("已处理至indexNum=1921 距上次日志提交=4 原有章节=1770 当前已入库=1922 累计新增=152 "
            + "本轮扫描累计提交=120 本次遇到占位=0 重试次数=1", progress.report(1921, 1922, 120, 0));
    }

    @Test
    void rewritingExistingChapterDoesNotIncreaseBookSize() {
        var progress = new ChapterProgress();
        progress.startScan(3204);
        assertTrue(progress.report(2942, 3204, 1, 1).contains("累计新增=0 本轮扫描累计提交=1"));
    }
}
