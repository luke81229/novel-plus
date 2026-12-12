package com.java2nb.novel.core;

import com.java2nb.novel.service.VisitorStatsService;

import com.java2nb.novel.controller.VisitorStatsController;
import com.java2nb.novel.core.config.WebsiteCodeDialect;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VisitorStatsTest {
    private final JdbcTemplate db = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1"));
    private final Instant time = Instant.parse("2026-12-13T15:57:00Z");
    private final WebsiteCodeDialect site;
    private final VisitorStatsService stats;

    VisitorStatsTest() {
        db.execute("create table website_info (id int,visitor_stats int)");
        db.update("insert into website_info values(1,2)");
        db.execute("create table site_visit_event(visit_day date, slot_key varchar(64),chapter_key varchar(64),"
                + "person_key varchar(64),last_seen bigint, primary key(visit_day,slot_key,chapter_key))");
        db.execute("create table site_visit_daily(visit_day date primary key,visitors bigint,chapter_reads bigint)");
        site = new WebsiteCodeDialect(db);
        stats = new VisitorStatsService(db,site);
    }

    @Test
    void deduplicatesGuestAccountDeviceAndChapter() {
        stats.record("phone",null,null,time);
        stats.record("phone",null,"123/456",time);
        stats.record("phone",null,"123/456",time.plusSeconds(1));
        assertEquals(new VisitorStatsService.Stats(1,1,1,1),stats.snapshot(time.plusSeconds(2)));
        stats.record("phone",1L,"123/456",time.plusSeconds(3));
        stats.record("pc",1L,"123/456",time.plusSeconds(4));
        stats.record("pc",1L,"123/457",time.plusSeconds(5));
        assertEquals(new VisitorStatsService.Stats(1,1,1,2),stats.snapshot(time.plusSeconds(6)));
        stats.record("pc",null,null,time.plusSeconds(7));
        assertEquals(1,stats.snapshot(time.plusSeconds(7)).today());
        stats.record("pc",2L,null,time.plusSeconds(8));
        stats.record("other",null,null,time.plusSeconds(9));
        assertEquals(new VisitorStatsService.Stats(3,3,3,2),stats.snapshot(time.plusSeconds(10)));
    }

    @Test
    void shanghaiMidnightAndReplay() {
        stats.record("device",null,"1/2",time);
        LocalDate day = LocalDate.of(2026,12,13);
        stats.summarize(day);
        stats.summarize(day.plusDays(1));
        assertEquals(new VisitorStatsService.Stats(1,0,1,0),stats.snapshot(time.plusSeconds(181)));
        assertEquals(0,stats.snapshot(time.plusSeconds(300)).online());
        stats.record("device",null,"1/2",time.plusSeconds(310));
        stats.summarize(day.plusDays(1));
        stats.summarize(day.plusDays(1));
        assertEquals(new VisitorStatsService.Stats(1,1,2,1),stats.snapshot(time.plusSeconds(311)));
        stats.summarize(day.plusDays(3));
        assertEquals(0,db.queryForObject("select count(*) from site_visit_event",Integer.class));
        assertEquals(2,stats.snapshot(time.plusSeconds(259200)).total());
    }

    @Test
    void filtersBotsAndHonorsCollectionOnly() {
        var visit = new VisitorStatsController.Visit("a".repeat(32),null,true,false);
        var request = new MockHttpServletRequest();
        request.addHeader("User-Agent","Mozilla/5.0 (compatible; Googlebot/2.1)");
        var controller = new VisitorStatsController(stats,site);
        assertNull(controller.visit(visit,request).getBody());
        assertEquals(0,stats.snapshot(Instant.now()).today());
        request = new MockHttpServletRequest();
        request.addHeader("User-Agent","Mozilla/5.0");
        db.update("update website_info set visitor_stats=1");
        assertNull(new VisitorStatsController(stats,new WebsiteCodeDialect(db)).visit(visit,request).getBody());
        assertEquals(1,stats.snapshot(Instant.now()).today());
        assertEquals(1,controller.visit(visit,request).getBody().today());
    }
}
