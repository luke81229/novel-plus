package com.java2nb.novel.core.crawl;

import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.BookContent;
import com.java2nb.novel.entity.BookIndex;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.utils.CrawlHttpClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CrawlParserTest {

    @Test
    void placeholderIsPersistedOnceThenReplacedInPlace() {
        for (boolean incremental : new boolean[]{true, false}) {
            var http = mock(CrawlHttpClient.class);
            var books = mock(BookService.class);
            var parser = new CrawlParser(http, books);
            ReflectionTestUtils.setField(parser, "incrementalChapterPersist", incremental);
            when(http.get(eq("https://example.test/source/"), anyString()))
                .thenReturn("id=10 name=first; id=20 name=middle; id=30 name=latest;");
            when(http.get(eq("https://example.test/source/20"), anyString()))
                .thenReturn("正在手打中", "正在手打中", "<body>   </body>", "<body>补回正文</body>");
            when(http.get(eq("https://example.test/source/30"), anyString())).thenReturn("<body>最新正文</body>");
            when(books.bookExistsById(1L)).thenReturn(true);
            var book = new Book();
            book.setId(1L);
            book.setWordCount(10);
            var existing = new HashMap<>(Map.of(0, index(10L, 0, "first")));
            var bodies = new HashMap<Long, String>();
            when(books.readChapterContent(eq(1L), any())).thenAnswer(call ->
                bodies.get(call.<BookIndex>getArgument(1).getId()));
            var saved = new java.util.ArrayList<Integer>();
            java.util.function.BiConsumer<BookIndex, BookContent> persist = (chapter, body) -> {
                saved.add(chapter.getIndexNum());
                existing.put(chapter.getIndexNum(), chapter);
                bodies.put(body.getIndexId(), body.getContent());
            };
            doAnswer(call -> {
                persist.accept(call.getArgument(1), call.getArgument(2));
                return null;
            }).when(books).appendCrawlChapterChunk(any(), any(), any(), anyMap());
            CrawlBookChapterHandler handler = chapters -> {
                for (int i = 0; i < chapters.getBookIndexList().size(); i++) {
                    persist.accept(chapters.getBookIndexList().get(i), chapters.getBookContentList().get(i));
                }
            };
            assertTrue(parser.parseBookIndexAndContent("source", book, simpleRule(), existing, handler));
            long id = existing.get(1).getId();
            assertEquals(0, existing.get(1).getWordCount());
            assertEquals("本章节正在手打中，请稍后再来阅读。", bodies.get(id));
            int original = book.getWordCount();
            assertEquals(10 + existing.get(2).getWordCount(), original);
            assertTrue(parser.parseBookIndexAndContent("source", book, simpleRule(), existing, handler));
            assertFalse(parser.parseBookIndexAndContent("source", book, simpleRule(), existing, handler));
            assertEquals(CrawlParser.PLACEHOLDER, bodies.get(id));
            assertEquals(java.util.List.of(1, 2), saved);
            assertTrue(parser.parseBookIndexAndContent("source", book, simpleRule(), existing, handler));
            assertTrue(parser.parseBookIndexAndContent("source", book, simpleRule(), existing, handler));
            assertEquals(java.util.List.of(1, 2, 1), saved);
            assertEquals("latest", book.getLastIndexName());
            assertEquals(id, existing.get(1).getId());
            assertEquals("补回正文", bodies.get(id));
            assertTrue(existing.get(1).getWordCount() > 0);
            assertEquals(original + existing.get(1).getWordCount(), book.getWordCount());
            verify(books, times(3)).readChapterContent(eq(1L), any());
        }
    }

    @Test
    void zeroWordsAloneDoesNotMarkPlaceholderAndRealContentIsProtected() {
        var http = mock(CrawlHttpClient.class);
        var books = mock(BookService.class);
        var parser = new CrawlParser(http, books);
        var book = new Book();
        book.setId(1L);
        when(books.bookExistsById(1L)).thenReturn(true);
        var first = index(10L, 0, "first");
        first.setWordCount(0);
        when(books.readChapterContent(1L, first)).thenReturn("原文正在手打中并非占位");
        when(http.get(eq("https://example.test/source/"), anyString()))
            .thenReturn("id=10 name=first; id=20 name=renamed;");
        when(http.get(eq("https://example.test/source/20"), anyString())).thenReturn("正在手打中");
        assertTrue(parser.parseBookIndexAndContent("source", book, simpleRule(),
            Map.of(0, first, 1, index(20L, 1, "old")), chapter -> fail("unexpected write")));
        verify(http, never()).get(eq("https://example.test/source/10"), anyString());
        verify(books, never()).appendCrawlChapterChunk(any(), any(), any(), anyMap());
    }

    @Test
    void rewritingEarlierChapterKeepsStoredLatestChapter() {
        checkLatestChapter(false);
    }

    @Test
    void appendingChapterAdvancesStoredLatestChapter() {
        checkLatestChapter(true);
    }

    @Test
    void missingChapterKeepsBookIncompleteInBothPersistenceModes() {
        for (boolean incremental : new boolean[] {true, false}) {
            var http = mock(CrawlHttpClient.class);
            var books = mock(BookService.class);
            var parser = new CrawlParser(http, books);
            ReflectionTestUtils.setField(parser, "incrementalChapterPersist", incremental);
            var rule = simpleRule();
            when(http.get(eq("https://example.test/source/"), anyString()))
                .thenReturn("id=10 name=first; id=20 name=latest; id=30 name=third; id=40 name=fourth;");
            when(http.get(eq("https://example.test/source/30"), anyString()))
                .thenReturn("<body>测试章节正文</body>");
            var book = new Book();
            book.setId(1L);
            book.setWordCount(20);
            var handler = mock(CrawlBookChapterHandler.class);
            assertFalse(parser.parseBookIndexAndContent("source", book, rule,
                new HashMap<>(Map.of(0, index(10L, 0, "first"), 1, index(20L, 1, "latest"))), handler));
            verify(books, times(incremental ? 1 : 0)).appendCrawlChapterChunk(any(), any(), any(), anyMap());
            verifyNoInteractions(handler);
        }
    }

    @Test
    void unchangedExistingBookIsCompleteInBatchMode() {
        var http = mock(CrawlHttpClient.class);
        var books = mock(BookService.class);
        var parser = new CrawlParser(http, books);
        when(http.get(eq("https://example.test/source/"), anyString()))
            .thenReturn("id=10 name=first; id=20 name=latest;");
        when(books.bookExistsById(1L)).thenReturn(true);
        var book = new Book();
        book.setId(1L);
        assertTrue(parser.parseBookIndexAndContent("source", book, simpleRule(),
            Map.of(0, index(10L, 0, "first"), 1, index(20L, 1, "latest")),
            chapter -> fail("unchanged book must not rewrite chapters")));
    }

    private RuleBean simpleRule() {
        var rule = new RuleBean();
        rule.setBookIndexUrl("https://example.test/{bookId}/");
        rule.setBookContentUrl("https://example.test/{bookId}/{indexId}");
        rule.setIndexIdPatten("id=(\\d+)");
        rule.setIndexNamePatten("name=([^;]+);");
        rule.setContentStart("<body>");
        rule.setContentEnd("</body>");
        return rule;
    }

    private void checkLatestChapter(boolean append) {
        var http = mock(CrawlHttpClient.class);
        var books = mock(BookService.class);
        var parser = new CrawlParser(http, books);
        ReflectionTestUtils.setField(parser, "incrementalChapterPersist", true);
        var rule = new RuleBean();
        rule.setBookIndexUrl("https://example.test/{bookId}/");
        rule.setBookContentUrl("https://example.test/{bookId}/{indexId}");
        rule.setIndexIdPatten("id=(\\d+)");
        rule.setIndexNamePatten("name=([^;]+);");
        rule.setContentStart("<body>");
        rule.setContentEnd("</body>");
        var first = index(10L, 0, "first");
        var tail = index(20L, 1, "latest");
        Map<Integer, BookIndex> existing = new HashMap<>(Map.of(0, first, 1, tail));
        String html = append ? "id=10 name=first; id=20 name=latest; id=30 name=new;"
            : "id=10 name=corrected; id=20 name=latest;";
        when(http.get(eq("https://example.test/source/"), anyString())).thenReturn(html);
        when(http.get(eq("https://example.test/source/" + (append ? "30" : "10")), anyString()))
            .thenReturn("<body>测试章节正文</body>");
        var book = new Book();
        book.setId(1L);
        book.setBookName("existing book");
        book.setWordCount(20);
        doAnswer(call -> {
            Book saved = call.getArgument(0);
            assertEquals(append ? "new" : "latest", saved.getLastIndexName());
            if (!append) assertEquals(20L, saved.getLastIndexId());
            assertNotNull(saved.getLastIndexUpdateTime());
            return null;
        }).when(books).appendCrawlChapterChunk(any(), any(), any(), anyMap());
        assertTrue(parser.parseBookIndexAndContent("source", book, rule, existing,
            chapter -> fail("incremental mode must commit each chapter")));
        verify(books, times(1)).appendCrawlChapterChunk(any(), any(), any(), anyMap());
    }

    private BookIndex index(long id, int number, String name) {
        var index = new BookIndex();
        index.setId(id);
        index.setIndexNum(number);
        index.setIndexName(name);
        index.setWordCount(10);
        return index;
    }
}
