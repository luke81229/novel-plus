package com.java2nb.novel.xiaoshuo;

import com.java2nb.novel.crawlpic.CrawlBookPicPersistService;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.CrawlSource;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.service.CrawlService;
import com.java2nb.novel.utils.CrawlHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class XiaoshuodbHotIngestServiceTest {

    @Test
    void failedLegacySyncKeepsCurrentBookAndPhaseForResume() {
        JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:checkpoint;MODE=MySQL"));
        // 保持一个锚连接，方法内其它连接关闭后内存库仍存在。
        try (var anchor = jdbc.getDataSource().getConnection()) {
            jdbc.execute("CREATE TABLE crawl_hot_ingest_checkpoint (id BIGINT PRIMARY KEY, source_id INT, batch_limit INT, cat_id INT, next_row_index INT, row_count INT, status VARCHAR(16), row_phase VARCHAR(24), inflight_row_index INT, inflight_xs_novel_id INT)");
            jdbc.update("INSERT INTO crawl_hot_ingest_checkpoint VALUES (1,1,2,1,0,2,'RUNNING','LEGACY',0,101)");
            jdbc.execute("CREATE SCHEMA xiaoshuodb");
            jdbc.execute("CREATE TABLE xiaoshuodb.author(id INT PRIMARY KEY, name VARCHAR(30))");
            jdbc.execute("CREATE TABLE xiaoshuodb.novel(id INT PRIMARY KEY, name VARCHAR(30), num_allvisit BIGINT, order_id INT, author_id INT)");
            jdbc.update("INSERT INTO xiaoshuodb.author VALUES(1,'author')");
            jdbc.update("INSERT INTO xiaoshuodb.novel VALUES(101,'first',100,2,1),(102,'second',90,2,1)");

            var crawl = mock(CrawlService.class);
            var source = new CrawlSource();
            source.setCrawlRule("{\"searchPostUrl\":\"https://example.test/search\",\"searchPostFormTemplate\":\"q={keyword}\",\"searchResultEntryPatten\":\"(id)(title)\"}");
            when(crawl.getCrawlSource(1)).thenReturn(source);
            var books = mock(BookService.class);
            var book = new Book();
            book.setId(10L);
            when(books.queryBookByBookNameAndAuthorName("first", "author")).thenReturn(book);
            var sync = mock(XiaoshuoLegacySyncService.class);
            doThrow(new DataAccessResourceFailureException("database unavailable")).when(sync).syncNpBook(10L);
            var covers = mock(CrawlBookPicPersistService.class);
            var factory = new DefaultListableBeanFactory();
            factory.registerSingleton("legacySync", sync);
            factory.registerSingleton("covers", covers);
            var executor = mock(ThreadPoolTaskExecutor.class);
            doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; })
                .when(executor).execute(any(Runnable.class));
            var service = new XiaoshuodbHotIngestService(new XiaoshuodbSyncProperties(), crawl, books,
                mock(CrawlHttpClient.class), jdbc, jdbc, executor,
                factory.getBeanProvider(XiaoshuoLegacySyncService.class),
                factory.getBeanProvider(CrawlBookPicPersistService.class));

            assertTrue(service.scheduleHotIngest(1, 2, 1));
            var checkpoint = service.hotIngestCheckpointSnapshot();
            assertEquals("LEGACY", checkpoint.get("checkpointRowPhase"));
            assertEquals("RUNNING", checkpoint.get("checkpointStatus"));
            assertEquals(0, checkpoint.get("checkpointNextRowIndex"));
            assertEquals(101, checkpoint.get("checkpointInflightXsNovelId"));
            assertFalse(service.isHotIngestRunning());
            verify(sync).syncNpBook(10L);
            verify(books, never()).queryBookByBookNameAndAuthorName(eq("second"), anyString());
            verifyNoInteractions(covers);
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
    }
}
