package com.java2nb.novel.xiaoshuo;

import com.java2nb.crawl.autoconfigure.XiaoshuoLegacyDataSourceAutoConfiguration;
import com.java2nb.novel.mapper.CrawlBookIndexMapper;
import com.java2nb.novel.mapper.CrawlBookMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class XiaoshuoLegacySyncSchedulingTest {

    @Test
    void serviceUsesConfiguredSchedulerAndFinalSyncRemovesMergedTask() {
        var properties = new XiaoshuodbSyncProperties();
        properties.getDatasource().setUrl("jdbc:mysql://127.0.0.1:3306/test");
        CrawlBookMapper books = mock(CrawlBookMapper.class);
        new ApplicationContextRunner()
            .withUserConfiguration(XiaoshuoLegacyDataSourceAutoConfiguration.class, XiaoshuoLegacySyncService.class)
            .withPropertyValues("xiaoshuodb.sync.enabled=true")
            .withBean(XiaoshuodbSyncProperties.class, () -> properties)
            .withBean(CrawlBookMapper.class, () -> books)
            .withBean(CrawlBookIndexMapper.class, () -> mock(CrawlBookIndexMapper.class))
            .withBean("jdbcTemplate", JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .run(context -> {
                assertNull(context.getStartupFailure());
                var service = context.getBean(XiaoshuoLegacySyncService.class);
                var scheduler = context.getBean("xiaoshuoLegacySyncScheduler", ThreadPoolTaskScheduler.class);
                assertEquals(2, scheduler.getScheduledThreadPoolExecutor().getCorePoolSize());
                for (int i = 0; i < 1000; i++) service.scheduleSync(1L);
                assertEquals(1, scheduler.getScheduledThreadPoolExecutor().getQueue().size());
                verifyNoInteractions(books);
                service.syncNpBook(1L);
                verify(books, times(1)).selectByPrimaryKey(1L);
                assertTrue(scheduler.getScheduledThreadPoolExecutor().getQueue().isEmpty());
            });
    }
}
