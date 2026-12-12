package com.java2nb.novel.service.impl;

import com.java2nb.novel.crawlpic.CrawlBookPicPersistService;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.BookContent;
import com.java2nb.novel.entity.BookIndex;
import com.java2nb.novel.mapper.BookCategoryMapper;
import com.java2nb.novel.mapper.CrawlBookIndexMapper;
import com.java2nb.novel.mapper.CrawlBookMapper;
import com.java2nb.novel.service.BookContentService;
import com.java2nb.novel.xiaoshuo.XiaoshuoLegacySyncService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.Mockito.*;

class BookServiceCompletionTest {

    @Test
    void chapterCommitsHaveNoPostProcessingUntilBookCompletes() {
        Fixture f = new Fixture();
        Map<Integer, BookIndex> indices = new HashMap<>();
        for (int i = 0; i < 100; i++) {
            var index = new BookIndex();
            index.setId(100L + i);
            index.setIndexNum(i);
            index.setIndexName("chapter " + i);
            index.setWordCount(1);
            f.service.appendCrawlChapterChunk(f.book, index, new BookContent(), indices);
        }
        verifyNoInteractions(f.sync, f.covers);
        f.service.completeCrawlBook(1L);
        verify(f.sync, times(1)).scheduleSync(1L);
        verify(f.covers, times(1)).schedulePersist(1L);
    }

    @Test
    void batchWritesAlsoWaitForExplicitBookCompletion() {
        Fixture f = new Fixture();
        var index = new BookIndex();
        index.setId(2L);
        index.setIndexNum(0);
        f.service.saveBookAndIndexAndContent(f.book, List.of(index), List.of(new BookContent()));
        f.service.updateBookAndIndexAndContent(f.book, List.of(index), List.of(new BookContent()), Map.of());
        verifyNoInteractions(f.sync, f.covers);
        f.service.completeCrawlBook(1L);
        verify(f.sync, times(1)).scheduleSync(1L);
        verify(f.covers, times(1)).schedulePersist(1L);
    }

    private static final class Fixture {
        final Book book = new Book();
        final XiaoshuoLegacySyncService sync = mock(XiaoshuoLegacySyncService.class);
        final CrawlBookPicPersistService covers = mock(CrawlBookPicPersistService.class);
        final BookServiceImpl service;

        Fixture() {
            book.setId(1L);
            book.setBookName("title");
            book.setAuthorName("author");
            var books = mock(CrawlBookMapper.class);
            when(books.selectByPrimaryKey(1L)).thenReturn(Optional.of(book));
            service = new BookServiceImpl(books, mock(BookCategoryMapper.class), mock(CrawlBookIndexMapper.class),
                Map.of("db", mock(BookContentService.class)), Optional.of(sync), Optional.of(covers), mock(JdbcTemplate.class));
            ReflectionTestUtils.setField(service, "storageType", "db");
        }
    }
}
