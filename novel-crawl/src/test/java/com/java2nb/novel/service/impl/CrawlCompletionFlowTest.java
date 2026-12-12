package com.java2nb.novel.service.impl;

import com.java2nb.novel.core.cache.CacheService;
import com.java2nb.novel.core.crawl.CrawlBookHandler;
import com.java2nb.novel.core.crawl.CrawlParser;
import com.java2nb.novel.core.crawl.RuleBean;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.mapper.CrawlSingleTaskMapper;
import com.java2nb.novel.mapper.CrawlSourceMapper;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.utils.CrawlHttpClient;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CrawlCompletionFlowTest {

    @Test
    void existingBookSchedulesPostProcessingOnlyAfterChapterScan() {
        Fixture f = new Fixture(true, true);
        assertTrue(f.service.parseBookAndSave(1, f.rule, 1, "source"));
        var order = inOrder(f.parser, f.books);
        order.verify(f.parser).parseBookIndexAndContent(eq("source"), any(), eq(f.rule), anyMap(), any(), any());
        order.verify(f.books).completeCrawlBook(1L);
        verify(f.books, times(1)).completeCrawlBook(1L);
    }

    @Test
    void newBookAlsoHasOneCompletionCallback() {
        Fixture f = new Fixture(false, true);
        assertTrue(f.service.parseBookAndSave(1, f.rule, 1, "source"));
        verify(f.books, times(1)).completeCrawlBook(anyLong());
    }

    @Test
    void hotIngestDefersPostProcessingToItsCheckpointPhases() {
        for (boolean existing : new boolean[] {true, false}) {
            Fixture f = new Fixture(existing, true);
            assertTrue(f.service.parseBookAndSave(1, f.rule, 1, "source", true));
            verify(f.books, never()).completeCrawlBook(anyLong());
        }
    }

    @Test
    void incompleteBookDoesNotSchedulePostProcessing() {
        Fixture f = new Fixture(true, false);
        assertFalse(f.service.parseBookAndSave(1, f.rule, 1, "source"));
        verify(f.books, never()).completeCrawlBook(anyLong());
    }

    private static final class Fixture {
        final CrawlParser parser = mock(CrawlParser.class);
        final BookService books = mock(BookService.class);
        final RuleBean rule = new RuleBean();
        final CrawlServiceImpl service;

        Fixture(boolean existing, boolean completed) {
            Book parsed = book();
            if (existing) {
                when(books.queryBookByBookNameAndAuthorName("title", "author")).thenReturn(book());
                when(books.queryBookById(1L)).thenReturn(book());
            }
            doAnswer(call -> {
                call.<CrawlBookHandler>getArgument(2).handle(parsed);
                return null;
            }).when(parser).parseBook(eq(rule), eq("source"), any());
            when(parser.parseBookIndexAndContent(eq("source"), any(), eq(rule), anyMap(), any(), any()))
                .thenAnswer(call -> {
                    verify(books, never()).completeCrawlBook(anyLong());
                    return completed;
                });
            service = new CrawlServiceImpl(parser, mock(CrawlSourceMapper.class), mock(CrawlSingleTaskMapper.class),
                books, mock(CacheService.class), mock(CrawlHttpClient.class));
        }

        private Book book() {
            var book = new Book();
            book.setId(1L);
            book.setBookName("title");
            book.setAuthorName("author");
            book.setWordCount(1);
            return book;
        }
    }
}
