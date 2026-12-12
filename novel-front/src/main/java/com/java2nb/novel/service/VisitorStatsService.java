package com.java2nb.novel.service;

import com.java2nb.novel.core.config.WebsiteCodeDialect;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
public class VisitorStatsService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final String COUNTS = """
        SELECT COUNT(DISTINCT person_key),
               COUNT(DISTINCT CASE WHEN chapter_key <> '-' THEN CONCAT(person_key, chapter_key) END)
        FROM site_visit_event WHERE visit_day = ?
        """;
    private final JdbcTemplate jdbc;
    private final WebsiteCodeDialect site;

    public record Stats(long online, long today, long total, long reads) {}

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // A slot is a browser or a signed-in account. Link the browser's earlier visits
    // to its first login of the day, without merging separate accounts on a shared device.
    @Transactional
    public void record(String device, Long userId, String chapter, Instant now) {
        Date day = Date.valueOf(now.atZone(ZONE).toLocalDate());
        String guest = digest("guest:" + device);
        String slot = userId == null ? guest : digest("user:" + userId);
        String person = slot;
        if (userId != null) {
            // Keep a browser-to-member link even if today's very first visit was signed in.
            jdbc.update("""
                INSERT IGNORE INTO site_visit_event (visit_day,slot_key,chapter_key,person_key,last_seen)
                VALUES (?,?,'-',?,?)
                """, day, guest, slot, now.toEpochMilli());
            jdbc.update("""
                UPDATE site_visit_event SET person_key=?
                WHERE visit_day=? AND slot_key=? AND person_key=?
                """, slot, day, guest, guest);
        } else {
            // A guest may have logged out after reading as a member.
            person = jdbc.query("SELECT person_key FROM site_visit_event WHERE visit_day=? AND slot_key=? LIMIT 1",
                    rs -> rs.next() ? rs.getString(1) : guest, day, guest);
        }
        jdbc.update("""
            INSERT INTO site_visit_event (visit_day,slot_key,chapter_key,person_key,last_seen)
            VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE last_seen=GREATEST(last_seen,?)
            """, day, slot, chapter == null ? "-" : digest(chapter), person, now.toEpochMilli(), now.toEpochMilli());
    }

    private long[] counts(Date day) {
        return jdbc.queryForObject(COUNTS, (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2)}, day);
    }

    public Stats snapshot(Instant now) {
        Date day = Date.valueOf(now.atZone(ZONE).toLocalDate());
        long[] today = counts(day);
        long online = jdbc.queryForObject("SELECT COUNT(DISTINCT person_key) FROM site_visit_event WHERE last_seen > ?",
                Long.class, now.minusSeconds(300).toEpochMilli());
        long past = jdbc.queryForObject("SELECT COALESCE(SUM(visitors),0) FROM site_visit_daily WHERE visit_day < ?",
                Long.class, day);
        return new Stats(online, today[0], past + today[0], today[1]);
    }

    // Recompute absolute totals on restart and after midnight. No increments on replay.
    @Scheduled(initialDelay = 1000, fixedDelay = 60000)
    @Transactional
    public void summarize() {
        if (site.visitorStatsMode() == 0) return;
        summarize(LocalDate.now(ZONE));
    }

    public void summarize(LocalDate today) {
        Date yesterday = Date.valueOf(today.minusDays(1));
        for (Date day : jdbc.queryForList("SELECT DISTINCT visit_day FROM site_visit_event WHERE visit_day <= ?",
                Date.class, Date.valueOf(today))) {
            long[] totals = counts(day);
            jdbc.update("""
                INSERT INTO site_visit_daily (visit_day,visitors,chapter_reads) VALUES (?,?,?)
                ON DUPLICATE KEY UPDATE visitors=?,chapter_reads=?
                """, day, totals[0], totals[1], totals[0], totals[1]);
        }
        jdbc.update("DELETE FROM site_visit_event WHERE visit_day < ?", yesterday);
    }
}
