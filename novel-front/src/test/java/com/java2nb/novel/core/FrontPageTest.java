package com.java2nb.novel.core;

import com.java2nb.novel.core.config.WebMvcConfig;
import com.java2nb.novel.core.filter.LanguagePageFilter;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;

import java.io.IOException;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FrontPageTest {
    @RestController
    static class PageProbe {
        @GetMapping("/book/{bookId}/{chapterId}.html")
        String chapter(@PathVariable("bookId") String bookId, @PathVariable("chapterId") String chapterId) {
            return bookId + ":" + chapterId;
        }
    }

    @Test
    void translatedUrlReachesSameChapterInSpringMvc() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PageProbe()).addFilters(new LanguagePageFilter()).build();
        for (String prefix : new String[]{"", "/en", "/zh-tw", "/zh-cn"}) {
            mvc.perform(get(prefix + "/book/123/456.html")).andExpect(status().isOk()).andExpect(content().string("123:456"));
        }
    }

    private final ResourceHttpRequestHandler resources = new ResourceHttpRequestHandler();

    private HandlerExceptionResolver resolver() {
        var resolvers = new ArrayList<HandlerExceptionResolver>();
        new WebMvcConfig().extendHandlerExceptionResolvers(resolvers);
        return resolvers.get(0);
    }

    @Test
    void languagePrefixesUseExistingPublicPages() throws Exception {
        check("GET", "/zh-tw/book/123/456.html", "/book/123/456.html");
        check("GET", "/zh-cn/book/indexList-123.html", "/book/indexList-123.html");
        check("HEAD", "/en/", "/");
        check("GET", "/en/about/newsInfo-23.html", "/about/newsInfo-23.html");
    }

    @Test
    void noAliasesForProtectedPagesAssetsOrApis() throws Exception {
        for (String url : new String[]{"/user/login.html", "/en/user/login.html", "/en/author/index.html",
            "/novel-ui/language.js", "/book/listUpdateRank", "/en/book/listUpdateRank"}) {
            check("GET", url, url);
        }
        check("POST", "/en/book/123.html", "/en/book/123.html");
    }

    private void check(String method, String path, String target) throws Exception {
        var request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setQueryString("p=2");
        var response = new MockHttpServletResponse();
        new LanguagePageFilter().doFilter(request, response, (req, res) -> {
            var page = (jakarta.servlet.http.HttpServletRequest) req;
            assertEquals(target, page.getRequestURI());
            assertEquals(target, page.getServletPath());
            assertEquals("p=2", page.getQueryString());
            res.getWriter().write("ok");
        });
        assertEquals("ok", response.getContentAsString());
    }

    @Test
    void missingAssetReturns404WithoutRenderingAnotherView() {
        var response = new MockHttpServletResponse();
        var result = resolver().resolveException(new MockHttpServletRequest("GET", "/robots.txt"), response,
            resources, new NoResourceFoundException(HttpMethod.GET, "robots.txt"));
        assertNotNull(result);
        assertTrue(result.isEmpty());
        assertEquals(404, response.getStatus());
    }

    @Test
    void disconnectedDownloadIsNotWrittenTwice() throws IOException {
        var response = new MockHttpServletResponse();
        response.getOutputStream().write(42);
        response.flushBuffer();
        var result = resolver().resolveException(new MockHttpServletRequest("GET", "/layui/layui.all.js"), response,
            resources, new IOException("Connection reset by peer"));
        assertNotNull(result);
        assertTrue(result.isEmpty());
        assertArrayEquals(new byte[]{42}, response.getContentAsByteArray());
    }

    @Test
    void unrelatedExceptionsAreStillHandledNormally() {
        var req = new MockHttpServletRequest();
        var res = new MockHttpServletResponse();
        assertNull(resolver().resolveException(req, res, resources, new IOException("Disk read failed")));
        assertNull(resolver().resolveException(req, res, new Object(), new IOException("Connection reset by peer")));
    }
}
