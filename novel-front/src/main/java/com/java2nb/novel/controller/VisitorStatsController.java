package com.java2nb.novel.controller;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.java2nb.novel.core.config.WebsiteCodeDialect;
import com.java2nb.novel.service.VisitorStatsService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

@Slf4j
@RestController
@RequiredArgsConstructor
public class VisitorStatsController extends BaseController {
    private static final Pattern BOT = Pattern.compile(
            "bot|spider|crawler|slurp|headless|preview|curl/|wget/|python-requests|scrapy|lighthouse",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DEVICE = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern CHAPTER = Pattern.compile("[0-9]{1,20}/[0-9]{1,20}");
    private final VisitorStatsService service;
    private final WebsiteCodeDialect site;
    private final Cache<Long, VisitorStatsService.Stats> snapshots = CacheBuilder.newBuilder()
            .maximumSize(2).expireAfterWrite(30, TimeUnit.SECONDS).build();
    private volatile long retryAfter;

    @PostMapping(value = "/site/visit", consumes = "application/json")
    public ResponseEntity<VisitorStatsService.Stats> visit(@RequestBody Visit visit, HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        String source = request.getHeader("Sec-Fetch-Site");
        int mode = site.visitorStatsMode();
        Instant now = Instant.now();
        if (mode == 0 || now.toEpochMilli() < retryAfter || ua == null || ua.isBlank() || BOT.matcher(ua).find()
                || (source != null && !"same-origin".equals(source))
                || visit.device() == null || !DEVICE.matcher(visit.device()).matches()
                || (visit.chapter() != null && !CHAPTER.matcher(visit.chapter()).matches())) {
            return ResponseEntity.noContent().build();
        }
        try {
            if (!visit.idle()) {
                var member = getUserDetails(request);
                service.record(visit.device(), member == null ? null : member.getId(), visit.chapter(), now);
            }
            if (mode != 2 || !visit.show()) return ResponseEntity.noContent().build();
            var stats = snapshots.get(now.getEpochSecond() / 30, () -> service.snapshot(now));
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(stats);
        } catch (Exception ex) {
            retryAfter = now.toEpochMilli() + 30000;
            log.warn("访客统计暂不可用，30 秒后重试 ({})", ex.getClass().getSimpleName());
            return ResponseEntity.noContent().build();
        }
    }

    public record Visit(String device, String chapter, boolean show, boolean idle) {}
}
