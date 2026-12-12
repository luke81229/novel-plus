package com.java2nb.novel.core.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/** Only page routes have language aliases. Keep API, asset and POST routes unchanged. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class LanguagePageFilter extends OncePerRequestFilter {
    private static final Pattern PAGE = Pattern.compile(
        "^/(?:zh-cn|zh-tw|en)(/(?:index|index[.]html|(?:book|about)/(?:[A-Za-z0-9_-]+/)?[A-Za-z0-9_-]+[.]html)?)?$");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String context = request.getContextPath();
        String path = request.getRequestURI().substring(context.length());
        var page = PAGE.matcher(path);
        if (("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())) && page.matches()) {
            String original = page.group(1) == null ? "/" : page.group(1);
            // Keep the browser URL and query intact, dispatch via the same controllers and access checks.
            chain.doFilter(new HttpServletRequestWrapper(request) {
                @Override public String getRequestURI() { return context + original; }
                @Override public String getServletPath() { return original; }
            }, response);
        } else {
            chain.doFilter(request, response);
        }
    }
}
