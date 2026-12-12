package com.java2nb.novel.xiaoshuo;

import com.java2nb.novel.core.crawl.ChapterProgress;
import com.java2nb.novel.crawlpic.CrawlBookPicPersistService;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.CrawlSource;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.service.CrawlService;
import com.java2nb.novel.utils.CrawlHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HotIngestCompletionOrderTest {

    @Test
    void onlySyncsLegacyOnceAfterNewSiteCompletes() throws Exception {
        try (Fixture f = new Fixture(true)) {
            assertTrue(f.service.scheduleHotIngest(1, 1, 1));
            var order = inOrder(f.crawl, f.sync, f.covers);
            order.verify(f.crawl).parseBookAndSave(eq(1), any(), eq(1), eq("id"), eq(true), any(ChapterProgress.class));
            order.verify(f.sync).syncNpBook(10L);
            order.verify(f.covers).persistCoverSynchronously(10L);
            verify(f.sync, times(1)).syncNpBook(10L);
            verify(f.sync, never()).scheduleSync(anyLong());
            assertEquals("DONE", f.service.hotIngestCheckpointSnapshot().get("checkpointStatus"));
        }
    }

    @Test
    void incompleteNewSiteKeepsIngestCheckpointAndNeverSyncsLegacy() throws Exception {
        try (Fixture f = new Fixture(false)) {
            assertTrue(f.service.scheduleHotIngest(1, 1, 1));
            var checkpoint = f.service.hotIngestCheckpointSnapshot();
            assertEquals("INGEST", checkpoint.get("checkpointRowPhase"));
            assertEquals("RUNNING", checkpoint.get("checkpointStatus"));
            assertEquals(0, checkpoint.get("checkpointNextRowIndex"));
            assertEquals(101, checkpoint.get("checkpointInflightXsNovelId"));
            verifyNoInteractions(f.sync, f.covers);
        }
    }

    @Test
    void reconnectRescansBookBeforeSingleLegacySync() throws Exception {
        try (Fixture f = new Fixture(true)) {
            doThrow(new RuntimeException(new SQLException("Read timed out", "08S01"))).doReturn(true)
                .when(f.crawl).parseBookAndSave(eq(1), any(), eq(1), eq("id"), eq(true), any(ChapterProgress.class));
            assertTrue(f.service.scheduleHotIngest(1, 1, 1));
            var order = inOrder(f.crawl, f.sync);
            order.verify(f.crawl, times(2)).parseBookAndSave(eq(1), any(), eq(1), eq("id"), eq(true), any(ChapterProgress.class));
            order.verify(f.sync).syncNpBook(10L);
            assertEquals("DONE", f.service.hotIngestCheckpointSnapshot().get("checkpointStatus"));
        }
    }

    @Test
    void persistentDisconnectAndConstraintFailureKeepCheckpoint() throws Exception {
        for (String state : new String[]{"08S01", "23000"}) {
            try (Fixture f = new Fixture(true)) {
                doThrow(new RuntimeException(new SQLException("failed", state)))
                    .when(f.crawl).parseBookAndSave(eq(1), any(), eq(1), eq("id"), eq(true), any(ChapterProgress.class));
                assertTrue(f.service.scheduleHotIngest(1, 1, 1));
                verify(f.crawl, times(state.equals("08S01") ? 3 : 1))
                    .parseBookAndSave(eq(1), any(), eq(1), eq("id"), eq(true), any(ChapterProgress.class));
                assertEquals("INGEST", f.service.hotIngestCheckpointSnapshot().get("checkpointRowPhase"));
                verifyNoInteractions(f.sync, f.covers);
            }
        }
    }

    private static final class Fixture implements AutoCloseable {
        final CrawlService crawl = mock(CrawlService.class);
        final XiaoshuoLegacySyncService sync = mock(XiaoshuoLegacySyncService.class);
        final CrawlBookPicPersistService covers = mock(CrawlBookPicPersistService.class);
        final Connection anchor;
        final XiaoshuodbHotIngestService service;

        Fixture(boolean complete) throws SQLException {
            var jdbc = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL"));
            anchor = jdbc.getDataSource().getConnection();
            jdbc.execute("CREATE TABLE crawl_hot_ingest_checkpoint (id BIGINT PRIMARY KEY, source_id INT, batch_limit INT, cat_id INT, next_row_index INT, row_count INT, status VARCHAR(16), row_phase VARCHAR(24), inflight_row_index INT, inflight_xs_novel_id INT)");
            jdbc.update("INSERT INTO crawl_hot_ingest_checkpoint VALUES(1,1,1,1,0,1,'RUNNING','INGEST',0,101)");
            jdbc.execute("CREATE TABLE crawl_xiaoshuo_novel_map(np_book_id BIGINT PRIMARY KEY, xs_novel_id INT, cover_downloaded INT, xs_num_allvisit BIGINT, xs_order_id INT, xs_hot_rank INT, xs_search_key VARCHAR(512), np_source_pic_url VARCHAR(2048))");
            jdbc.execute("CREATE SCHEMA xiaoshuodb");
            jdbc.execute("CREATE TABLE xiaoshuodb.author(id INT PRIMARY KEY, name VARCHAR(30))");
            jdbc.execute("CREATE TABLE xiaoshuodb.novel(id INT PRIMARY KEY, name VARCHAR(30), num_allvisit BIGINT, order_id INT, author_id INT)");
            jdbc.update("INSERT INTO xiaoshuodb.author VALUES(1,'author')");
            jdbc.update("INSERT INTO xiaoshuodb.novel VALUES(101,'title',100,2,1)");
            var source = new CrawlSource();
            source.setCrawlRule("{\"searchPostUrl\":\"https://example.test/search\",\"searchPostFormTemplate\":\"q={keyword}\",\"searchResultEntryPatten\":\"(id)(title)\"}");
            when(crawl.getCrawlSource(1)).thenReturn(source);
            when(crawl.parseBookAndSave(eq(1), any(), eq(1), eq("id"), eq(true), any(ChapterProgress.class))).thenAnswer(call -> {
                verifyNoInteractions(sync, covers);
                return complete;
            });
            var books = mock(BookService.class);
            var book = new Book();
            book.setId(10L);
            when(books.queryBookByBookNameAndAuthorName("title", "author")).thenReturn(book);
            var http = mock(CrawlHttpClient.class);
            when(http.post(anyString(), anyString(), anyString())).thenReturn("idtitle");
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("sync", sync);
            beans.registerSingleton("covers", covers);
            var executor = mock(ThreadPoolTaskExecutor.class);
            doAnswer(call -> { call.<Runnable>getArgument(0).run(); return null; })
                .when(executor).execute(any(Runnable.class));
            service = new XiaoshuodbHotIngestService(new XiaoshuodbSyncProperties(), crawl, books, http, jdbc, jdbc,
                executor, beans.getBeanProvider(XiaoshuoLegacySyncService.class), beans.getBeanProvider(CrawlBookPicPersistService.class));
        }

        public void close() throws SQLException {
            anchor.close();
        }
    }
}
