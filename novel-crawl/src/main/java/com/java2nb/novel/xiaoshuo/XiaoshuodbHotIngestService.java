package com.java2nb.novel.xiaoshuo;

import com.java2nb.novel.core.crawl.ChapterProgress;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.java2nb.novel.core.crawl.RuleBean;
import com.java2nb.novel.crawlpic.CrawlBookPicPersistService;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.CrawlSource;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.service.CrawlService;
import com.java2nb.novel.utils.CrawlHttpClient;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 xiaoshuodb 按访问量拉书，在爬虫源上 POST 搜索；仅当结果书名与老站完全一致时调用 {@link com.java2nb.novel.service.CrawlService#parseBookAndSave}，
 * 并回写 {@code crawl_xiaoshuo_novel_map} 排行字段。与「开启爬虫源」分类列表线程独立。
 * <p>断点续跑：{@code crawl_hot_ingest_checkpoint}（单行 id=1），子阶段 INGEST → LEGACY（同步老库+写映射）→ COVER（同步封面），见 {@code doc/sql/20260413_crawl_hot_ingest_checkpoint.sql}；
 * 重启续跑可用 {@code inflight_xs_novel_id} 锚定老站书，见 {@code doc/sql/20260414_crawl_hot_ingest_inflight_xs_novel_id.sql}。</p>
 */
@Service
@ConditionalOnProperty(prefix = "xiaoshuodb.sync", name = "enabled", havingValue = "true")
@Slf4j
public class XiaoshuodbHotIngestService {

    private static final long CHECKPOINT_PK = 1L;
    private static final String ST_RUNNING = "RUNNING";
    private static final String ST_DONE = "DONE";
    private static final String ST_STOPPED = "STOPPED";

    private static final String PHS_LIST = "LIST";
    private static final String PHS_INGEST = "INGEST";
    private static final String PHS_LEGACY = "LEGACY";
    private static final String PHS_COVER = "COVER";

    private final XiaoshuodbSyncProperties properties;
    private final CrawlService crawlService;
    private final BookService bookService;
    private final CrawlHttpClient crawlHttpClient;
    private final JdbcTemplate xiaoshuoJdbc;
    private final JdbcTemplate primaryJdbcTemplate;
    private final ThreadPoolTaskExecutor xiaoshuoHotIngestExecutor;
    private final ObjectProvider<XiaoshuoLegacySyncService> legacySyncService;
    private final ObjectProvider<CrawlBookPicPersistService> crawlBookPicPersistService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final AtomicBoolean hotIngestBusy = new AtomicBoolean(false);
    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private volatile Integer activeHotIngestSourceId;

    public XiaoshuodbHotIngestService(XiaoshuodbSyncProperties properties, CrawlService crawlService,
        BookService bookService, CrawlHttpClient crawlHttpClient,
        @Qualifier("xiaoshuoLegacyJdbcTemplate") JdbcTemplate xiaoshuoJdbc,
        @Qualifier("jdbcTemplate") JdbcTemplate primaryJdbcTemplate,
        @Qualifier("xiaoshuoHotIngestExecutor") ThreadPoolTaskExecutor xiaoshuoHotIngestExecutor,
        ObjectProvider<XiaoshuoLegacySyncService> legacySyncService,
        ObjectProvider<CrawlBookPicPersistService> crawlBookPicPersistService) {
        this.properties = properties;
        this.crawlService = crawlService;
        this.bookService = bookService;
        this.crawlHttpClient = crawlHttpClient;
        this.xiaoshuoJdbc = xiaoshuoJdbc;
        this.primaryJdbcTemplate = primaryJdbcTemplate;
        this.xiaoshuoHotIngestExecutor = xiaoshuoHotIngestExecutor;
        this.legacySyncService = legacySyncService;
        this.crawlBookPicPersistService = crawlBookPicPersistService;
    }

    public boolean scheduleHotIngest(Integer sourceId, Integer limit, Integer catId) {
        return scheduleHotIngest(sourceId, limit, catId, false);
    }

    public boolean scheduleHotIngest(Integer sourceId, Integer limit, Integer catId, boolean forceRestart) {
        if (sourceId == null) {
            log.warn("hotIngest: skip, sourceId is null");
            return false;
        }
        if (!hotIngestBusy.compareAndSet(false, true)) {
            log.warn("hotIngest: busy, reject duplicate schedule sourceId={}", sourceId);
            return false;
        }
        stopRequested.set(false);
        activeHotIngestSourceId = sourceId;
        xiaoshuoHotIngestExecutor.execute(() -> {
            try {
                runHotIngestBody(sourceId, limit, catId, forceRestart);
            } catch (Exception e) {
                log.error("hotIngest: batch failed sourceId={}", sourceId, e);
            } finally {
                hotIngestBusy.set(false);
                activeHotIngestSourceId = null;
                stopRequested.set(false);
            }
        });
        return true;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady(ApplicationReadyEvent event) {
        if (!properties.getHotIngest().isResumeOnStartup()) {
            return;
        }
        xiaoshuoHotIngestExecutor.execute(this::tryResumeHotIngestAfterStartup);
    }

    private void tryResumeHotIngestAfterStartup() {
        try {
            ensureCheckpointRowExists();
            Optional<HotIngestCheckpoint> cpOpt = loadCheckpoint();
            if (cpOpt.isEmpty()) {
                return;
            }
            HotIngestCheckpoint cp = cpOpt.get();
            if (!ST_RUNNING.equals(cp.status())) {
                return;
            }
            if (cp.sourceId() == null || cp.rowCount() <= 0) {
                markCheckpointDone();
                return;
            }
            if (cp.nextRowIndex() >= cp.rowCount() && PHS_LIST.equals(cp.rowPhase())) {
                markCheckpointDone();
                return;
            }
            if (!hotIngestBusy.compareAndSet(false, true)) {
                log.debug("hotIngest: startup resume skipped, another worker holds busy");
                return;
            }
            stopRequested.set(false);
            activeHotIngestSourceId = cp.sourceId();
            try {
                log.info("hotIngest: startup resume sourceId={} row={}/{} phase={}", cp.sourceId(), cp.nextRowIndex(),
                    cp.rowCount(), cp.rowPhase());
                runHotIngestBody(cp.sourceId(), cp.batchLimit(), cp.catId(), false);
            } catch (Exception e) {
                log.error("hotIngest: startup resume failed sourceId={}", cp.sourceId(), e);
            } finally {
                hotIngestBusy.set(false);
                activeHotIngestSourceId = null;
                stopRequested.set(false);
            }
        } catch (Exception e) {
            log.warn("hotIngest: startup resume probe failed (checkpoint table missing?): {}", e.getMessage());
        }
    }

    public void requestStopHotIngest() {
        if (hotIngestBusy.get()) {
            stopRequested.set(true);
            log.info("hotIngest: stop requested");
        }
    }

    public boolean isHotIngestRunning() {
        return hotIngestBusy.get();
    }

    public boolean isStopRequested() {
        return stopRequested.get();
    }

    public Integer getActiveHotIngestSourceId() {
        return activeHotIngestSourceId;
    }

    public Map<String, Object> hotIngestCheckpointSnapshot() {
        Map<String, Object> m = new HashMap<>(12);
        try {
            ensureCheckpointRowExists();
            loadCheckpoint().ifPresentOrElse(cp -> {
                m.put("checkpointStatus", cp.status());
                m.put("checkpointSourceId", cp.sourceId());
                m.put("checkpointBatchLimit", cp.batchLimit());
                m.put("checkpointCatId", cp.catId());
                m.put("checkpointNextRowIndex", cp.nextRowIndex());
                m.put("checkpointRowCount", cp.rowCount());
                m.put("checkpointRowPhase", cp.rowPhase());
                m.put("checkpointInflightRowIndex", cp.inflightRowIndex());
                m.put("checkpointInflightXsNovelId", cp.inflightXsNovelId());
            }, () -> m.put("checkpointStatus", "NONE"));
        } catch (Exception e) {
            m.put("checkpointStatus", "ERROR");
            m.put("checkpointError", e.getMessage());
        }
        return m;
    }

    private void runHotIngestBody(Integer sourceId, Integer limit, Integer catId, boolean forceRestart) {
        final int crawlSourceId = sourceId;
        CrawlSource source = crawlService.getCrawlSource(crawlSourceId);
        if (source == null || StringUtils.isBlank(source.getCrawlRule())) {
            log.warn("hotIngest: crawl source missing or empty rule sourceId={}", crawlSourceId);
            abandonCheckpoint("crawl source missing or empty rule");
            return;
        }
        RuleBean rule;
        try {
            rule = objectMapper.readValue(source.getCrawlRule(), RuleBean.class);
        } catch (Exception e) {
            log.error("hotIngest: invalid crawl_rule json sourceId={}", crawlSourceId, e);
            abandonCheckpoint("invalid crawl_rule json");
            return;
        }
        if (StringUtils.isAnyBlank(rule.getSearchPostUrl(), rule.getSearchPostFormTemplate(),
            rule.getSearchResultEntryPatten())) {
            log.warn(
                "hotIngest: rule missing searchPostUrl/searchPostFormTemplate/searchResultEntryPatten sourceId={}",
                crawlSourceId);
            abandonCheckpoint("rule missing search fields");
            return;
        }
        Pattern entryPat;
        try {
            entryPat = Pattern.compile(rule.getSearchResultEntryPatten(), Pattern.DOTALL);
        } catch (Exception e) {
            log.error("hotIngest: invalid searchResultEntryPatten sourceId={}", crawlSourceId, e);
            abandonCheckpoint("invalid searchResultEntryPatten");
            return;
        }

        int cap = Math.max(1, properties.getHotIngest().getMaxBatch());
        int rawLimit = limit == null ? cap : limit;
        if (rawLimit < 1) {
            rawLimit = cap;
        }
        final int max = Math.min(rawLimit, cap);

        final int useCatId = catId != null ? catId : properties.getHotIngest().getDefaultCatId();
        String schema = quoteIdentifier(properties.getLegacySchema());

        List<LegacyHotRow> rows = xiaoshuoJdbc.query(
            "SELECT n.id, n.name, n.num_allvisit, n.order_id, au.name AS author_name FROM " + schema + ".novel n "
                + "INNER JOIN " + schema + ".author au ON au.id = n.author_id "
                + "ORDER BY n.num_allvisit DESC LIMIT ?",
            (rs, i) -> {
                int xsId = rs.getInt("id");
                String title = rs.getString("name");
                long visit = rs.getLong("num_allvisit");
                Integer ord = null;
                int o = rs.getInt("order_id");
                if (!rs.wasNull()) {
                    ord = o;
                }
                return new LegacyHotRow(xsId, title, visit, ord, rs.getString("author_name"));
            },
            max);

        if (rows.isEmpty()) {
            log.warn("hotIngest: legacy hot list empty sourceId={}", crawlSourceId);
            abandonCheckpoint("legacy list empty");
            return;
        }

        ensureCheckpointRowExists();
        final Optional<HotIngestCheckpoint> resumeCp = !forceRestart ? loadCheckpoint() : Optional.empty();
        int startIdx = 0;
        if (!forceRestart) {
            if (resumeCp.isPresent()) {
                HotIngestCheckpoint cp = resumeCp.get();
                if (canResume(cp, crawlSourceId, max, useCatId)) {
                    String phase = StringUtils.defaultIfBlank(cp.rowPhase(), PHS_LIST);
                    boolean anchored = false;
                    Integer anchorXs = cp.inflightXsNovelId();
                    if (anchorXs != null) {
                        for (int j = 0; j < rows.size(); j++) {
                            if (rows.get(j).xsNovelId() == anchorXs) {
                                startIdx = j;
                                anchored = true;
                                log.info("hotIngest: resume anchored xsNovelId={} rowIndex={}/{} phase={}", anchorXs,
                                    startIdx, rows.size(), phase);
                                break;
                            }
                        }
                    }
                    if (!anchored) {
                        if (PHS_LIST.equals(phase)) {
                            startIdx = Math.min(Math.max(cp.nextRowIndex(), 0), rows.size());
                        } else if (cp.inflightRowIndex() != null) {
                            startIdx = Math.min(Math.max(cp.inflightRowIndex(), 0), rows.size() - 1);
                        } else {
                            startIdx = Math.min(Math.max(cp.nextRowIndex(), 0), rows.size());
                        }
                    }
                    log.info("hotIngest: resume sourceId={} rowIndex={}/{} phase={}", crawlSourceId, startIdx,
                        rows.size(), phase);
                }
            }
        } else {
            log.info("hotIngest: forceRestart=true, ignore checkpoint sourceId={}", crawlSourceId);
        }

        if (startIdx >= rows.size()) {
            markCheckpointDone();
            log.info("hotIngest: checkpoint already past end, marked DONE sourceId={}", crawlSourceId);
            return;
        }

        boolean resumeMidRow = resumeCp.filter(cp -> canResume(cp, crawlSourceId, max, useCatId)).map(cp -> {
            String phase = StringUtils.defaultIfBlank(cp.rowPhase(), PHS_LIST);
            return !PHS_LIST.equals(phase) && cp.inflightRowIndex() != null;
        }).orElse(false);

        if (resumeMidRow) {
            touchCheckpointRunningKeepCursor(crawlSourceId, max, useCatId, rows.size());
        } else {
            upsertCheckpointRunning(crawlSourceId, max, useCatId, startIdx, rows.size());
        }

        boolean userStopped = false;
        for (int i = startIdx; i < rows.size(); i++) {
            if (stopRequested.get()) {
                persistCheckpointStop(i, rows.size(), crawlSourceId, max, useCatId, PHS_INGEST, i,
                    rows.get(i).xsNovelId());
                userStopped = true;
                log.info("hotIngest: stopped by user request sourceId={} at rowIndex={}", crawlSourceId, i);
                break;
            }
            try {
                if (processHotRowWithPhases(i, rule, entryPat, useCatId, crawlSourceId, max, rows)) {
                    userStopped = true;
                    break;
                }
            } catch (IngestStopped stopped) {
                persistCheckpointStop(i, rows.size(), crawlSourceId, max, useCatId, PHS_INGEST, i,
                    rows.get(i).xsNovelId());
                userStopped = true;
                break;
            }
        }
        if (!userStopped) {
            markCheckpointDone();
        }
        log.info("hotIngest: finished sourceId={} rows={} userStopped={}", crawlSourceId, rows.size(), userStopped);
    }

    private static final class IngestStopped extends RuntimeException { }

    // 事务退出后整本重新核对已提交的目录，不直接重放结果不确定的 INSERT。
    private boolean ingestWithReconnect(int catId, RuleBean rule, int sourceId, String sourceBookId, String title) {
        ChapterProgress progress = new ChapterProgress();
        for (int attempt = 1; ; attempt++) {
            try {
                if (attempt > 1) {
                    progress.retry();
                }
                return crawlService.parseBookAndSave(catId, rule, sourceId, sourceBookId, true, progress);
            } catch (RuntimeException failure) {
                if (stopRequested.get()) {
                    throw new IngestStopped();
                }
                if (attempt >= 3 || !MysqlReadRetry.isConnectionFailure(failure)
                    || TransactionSynchronizationManager.isActualTransactionActive()
                    || Thread.currentThread().isInterrupted()) {
                    throw failure;
                }
                long delayMs = 1000L * attempt;
                log.warn("hotIngest: database connection failed, reload chapter index title={} sourceId={} "
                    + "sourceBookId={} attempt={}/3 delayMs={} cause={}", title, sourceId, sourceBookId,
                    attempt + 1, delayMs, failure.getClass().getSimpleName());
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw failure;
                }
                if (stopRequested.get()) {
                    throw new IngestStopped();
                }
            }
        }
    }

    /**
     * @return {@code true} 用户请求停止并已写断点
     */
    private boolean processHotRowWithPhases(int i, RuleBean rule, Pattern entryPat, int useCatId, int sourceId,
        int batchLimit, List<LegacyHotRow> rows) {
        LegacyHotRow row = rows.get(i);
        int rank = i + 1;
        int rowCount = rows.size();
        RowPhasePlan plan = resolvePhasePlan(i);

        String legacyTitle = StringUtils.trimToEmpty(row.novelName());
        if (StringUtils.isBlank(legacyTitle)) {
            advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
            return false;
        }

        Book np = null;
        if (plan.runIngest()) {
            saveSubPhase(PHS_INGEST, i, i, rowCount, sourceId, batchLimit, useCatId, row.xsNovelId());
            if (stopRequested.get()) {
                persistCheckpointStop(i, rowCount, sourceId, batchLimit, useCatId, PHS_INGEST, i, row.xsNovelId());
                return true;
            }
            String encoded;
            try {
                encoded = URLEncoder.encode(legacyTitle, StandardCharsets.UTF_8);
            } catch (Exception e) {
                log.warn("hotIngest: encode title failed xsNovelId={}", row.xsNovelId(), e);
                advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                return false;
            }
            String form = rule.getSearchPostFormTemplate().replace("{keyword}", encoded);
            String postCharset = StringUtils.defaultIfBlank(rule.getSearchPostCharset(), rule.getCharset());
            String html = crawlHttpClient.post(rule.getSearchPostUrl(), form, postCharset);
            if (StringUtils.isBlank(html)) {
                log.warn("hotIngest: empty search HTML xsNovelId={} title={}", row.xsNovelId(), legacyTitle);
                advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                return false;
            }
            String sourceBookId = findSourceBookIdExactTitle(html, legacyTitle, entryPat);
            if (sourceBookId == null) {
                log.info("hotIngest: no exact title match on source xsNovelId={} title={}", row.xsNovelId(),
                    legacyTitle);
                advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                return false;
            }
            boolean ok = ingestWithReconnect(useCatId, rule, sourceId, sourceBookId, legacyTitle);
            if (!ok) {
                throw new IllegalStateException("hotIngest: chapter ingest incomplete, keep INGEST checkpoint xsNovelId="
                    + row.xsNovelId() + " sourceBookId=" + sourceBookId);
            }
            np = bookService.queryBookByBookNameAndAuthorName(legacyTitle, row.authorName());
            if (np == null || np.getId() == null) {
                log.warn("hotIngest: book not found in novel_plus after ingest title={} author={}", legacyTitle,
                    row.authorName());
                advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                return false;
            }
        } else {
            np = bookService.queryBookByBookNameAndAuthorName(legacyTitle, row.authorName());
            if (np == null || np.getId() == null) {
                log.warn("hotIngest: resume LEGACY/COVER but book missing title={} — redo INGEST from scratch",
                    legacyTitle);
                saveSubPhase(PHS_LIST, null, i, rowCount, sourceId, batchLimit, useCatId, null);
                saveSubPhase(PHS_INGEST, i, i, rowCount, sourceId, batchLimit, useCatId, row.xsNovelId());
                if (stopRequested.get()) {
                    persistCheckpointStop(i, rowCount, sourceId, batchLimit, useCatId, PHS_INGEST, i, row.xsNovelId());
                    return true;
                }
                String encoded;
                try {
                    encoded = URLEncoder.encode(legacyTitle, StandardCharsets.UTF_8);
                } catch (Exception e) {
                    log.warn("hotIngest: encode title failed xsNovelId={}", row.xsNovelId(), e);
                    advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                    return false;
                }
                String form = rule.getSearchPostFormTemplate().replace("{keyword}", encoded);
                String postCharset = StringUtils.defaultIfBlank(rule.getSearchPostCharset(), rule.getCharset());
                String html = crawlHttpClient.post(rule.getSearchPostUrl(), form, postCharset);
                if (StringUtils.isBlank(html)) {
                    advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                    return false;
                }
                String sourceBookId = findSourceBookIdExactTitle(html, legacyTitle, entryPat);
                if (sourceBookId == null) {
                    advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                    return false;
                }
                boolean ok = ingestWithReconnect(useCatId, rule, sourceId, sourceBookId, legacyTitle);
                if (!ok) {
                    throw new IllegalStateException("hotIngest: chapter ingest incomplete, keep INGEST checkpoint xsNovelId="
                        + row.xsNovelId() + " sourceBookId=" + sourceBookId);
                }
                np = bookService.queryBookByBookNameAndAuthorName(legacyTitle, row.authorName());
                if (np == null || np.getId() == null) {
                    advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
                    return false;
                }
                plan = new RowPhasePlan(false, true, true);
            }
        }

        final Book npRef = np;
        if (plan.runLegacy()) {
            saveSubPhase(PHS_LEGACY, i, i, rowCount, sourceId, batchLimit, useCatId, row.xsNovelId());
            if (stopRequested.get()) {
                persistCheckpointStop(i, rowCount, sourceId, batchLimit, useCatId, PHS_LEGACY, i, row.xsNovelId());
                return true;
            }
            // 同步失败交由批次入口记录异常，保留 LEGACY 断点；不可继续写映射或推进到 COVER。
            legacySyncService.ifAvailable(svc -> svc.syncNpBook(npRef.getId()));
            upsertMapAfterHotIngest(npRef.getId(), row.xsNovelId(), row.numAllvisit(), row.orderId(), rank, legacyTitle,
                snapshotNpSourcePicUrl(npRef));
        }

        if (plan.runCover()) {
            saveSubPhase(PHS_COVER, i, i, rowCount, sourceId, batchLimit, useCatId, row.xsNovelId());
            if (stopRequested.get()) {
                persistCheckpointStop(i, rowCount, sourceId, batchLimit, useCatId, PHS_COVER, i, row.xsNovelId());
                return true;
            }
            crawlBookPicPersistService.ifAvailable(svc -> {
                try {
                    svc.persistCoverSynchronously(npRef.getId());
                } catch (Exception e) {
                    log.warn("hotIngest: cover persist npBookId={}: {}", npRef.getId(), e.getMessage());
                }
            });
        }

        log.info("hotIngest: ok rank={} npBookId={} xsNovelId={}", rank, npRef.getId(), row.xsNovelId());
        advanceRowCheckpoint(i + 1, rowCount, sourceId, batchLimit, useCatId);
        return false;
    }

    private RowPhasePlan resolvePhasePlan(int i) {
        Optional<HotIngestCheckpoint> o = loadCheckpoint();
        if (o.isEmpty()) {
            return RowPhasePlan.all();
        }
        HotIngestCheckpoint c = o.get();
        if (c.inflightRowIndex() == null || c.inflightRowIndex() != i) {
            return RowPhasePlan.all();
        }
        if (PHS_LEGACY.equals(c.rowPhase())) {
            return new RowPhasePlan(false, true, true);
        }
        if (PHS_COVER.equals(c.rowPhase())) {
            return new RowPhasePlan(false, false, true);
        }
        if (PHS_INGEST.equals(c.rowPhase())) {
            return RowPhasePlan.all();
        }
        return RowPhasePlan.all();
    }

    private record RowPhasePlan(boolean runIngest, boolean runLegacy, boolean runCover) {
        static RowPhasePlan all() {
            return new RowPhasePlan(true, true, true);
        }
    }

    private static boolean canResume(HotIngestCheckpoint cp, int sourceId, int batchLimit, int catId) {
        if (cp.sourceId() == null || cp.sourceId() != sourceId) {
            return false;
        }
        if (cp.batchLimit() != batchLimit || cp.catId() != catId) {
            return false;
        }
        if (!ST_RUNNING.equals(cp.status()) && !ST_STOPPED.equals(cp.status())) {
            return false;
        }
        if (cp.nextRowIndex() < cp.rowCount()) {
            return true;
        }
        return !PHS_LIST.equals(cp.rowPhase()) && cp.inflightRowIndex() != null && cp.inflightRowIndex() < cp.rowCount();
    }

    private void ensureCheckpointRowExists() {
        try {
            primaryJdbcTemplate.update(
                "INSERT IGNORE INTO crawl_hot_ingest_checkpoint (id, source_id, batch_limit, cat_id, next_row_index, row_count, status, row_phase, inflight_row_index, inflight_xs_novel_id) "
                    + "VALUES (?, NULL, 0, 0, 0, 0, ?, ?, NULL, NULL)",
                CHECKPOINT_PK, ST_DONE, PHS_LIST);
        } catch (Exception e) {
            log.debug("hotIngest: ensureCheckpointRowExists: {}", e.getMessage());
        }
    }

    private Optional<HotIngestCheckpoint> loadCheckpoint() {
        try {
            List<HotIngestCheckpoint> list = primaryJdbcTemplate.query(
                "SELECT source_id, batch_limit, cat_id, next_row_index, row_count, status, row_phase, inflight_row_index, inflight_xs_novel_id FROM crawl_hot_ingest_checkpoint WHERE id = ?",
                (rs, rn) -> new HotIngestCheckpoint(
                    rs.getObject("source_id") == null ? null : rs.getInt("source_id"),
                    rs.getInt("batch_limit"),
                    rs.getInt("cat_id"),
                    rs.getInt("next_row_index"),
                    rs.getInt("row_count"),
                    rs.getString("status"),
                    rs.getString("row_phase"),
                    rs.getObject("inflight_row_index") == null ? null : rs.getInt("inflight_row_index"),
                    rs.getObject("inflight_xs_novel_id") == null ? null : rs.getInt("inflight_xs_novel_id")),
                CHECKPOINT_PK);
            return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
        } catch (Exception e) {
            log.warn(
                "hotIngest: load checkpoint failed (run doc/sql/20260413_crawl_hot_ingest_checkpoint.sql and 20260414_crawl_hot_ingest_inflight_xs_novel_id.sql if upgrading): {}",
                e.getMessage());
            return Optional.empty();
        }
    }

    private void upsertCheckpointRunning(int sourceId, int batchLimit, int catId, int nextRowIndex, int rowCount) {
        try {
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET source_id = ?, batch_limit = ?, cat_id = ?, next_row_index = ?, row_count = ?, status = ?, row_phase = ?, inflight_row_index = NULL, inflight_xs_novel_id = NULL WHERE id = ?",
                sourceId, batchLimit, catId, nextRowIndex, rowCount, ST_RUNNING, PHS_LIST, CHECKPOINT_PK);
        } catch (Exception e) {
            log.warn("hotIngest: upsert checkpoint RUNNING failed: {}", e.getMessage());
        }
    }

    /** 子阶段续跑：不覆盖 next_row_index / row_phase / inflight，仅刷新 RUNNING 与 row_count 等。 */
    private void touchCheckpointRunningKeepCursor(int sourceId, int batchLimit, int catId, int rowCount) {
        try {
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET source_id = ?, batch_limit = ?, cat_id = ?, row_count = ?, status = ? WHERE id = ?",
                sourceId, batchLimit, catId, rowCount, ST_RUNNING, CHECKPOINT_PK);
        } catch (Exception e) {
            log.warn("hotIngest: touch checkpoint RUNNING failed: {}", e.getMessage());
        }
    }

    private void advanceRowCheckpoint(int nextRowIndex, int rowCount, int sourceId, int batchLimit, int catId) {
        try {
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET next_row_index = ?, row_count = ?, source_id = ?, batch_limit = ?, cat_id = ?, status = ?, row_phase = ?, inflight_row_index = NULL, inflight_xs_novel_id = NULL WHERE id = ?",
                nextRowIndex, rowCount, sourceId, batchLimit, catId, ST_RUNNING, PHS_LIST, CHECKPOINT_PK);
        } catch (Exception e) {
            log.warn("hotIngest: advance checkpoint failed: {}", e.getMessage());
        }
    }

    private void saveSubPhase(String rowPhase, Integer inflightRow, int nextRowIndex, int rowCount, int sourceId,
        int batchLimit, int catId, Integer inflightXsNovelId) {
        try {
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET row_phase = ?, inflight_row_index = ?, next_row_index = ?, row_count = ?, source_id = ?, batch_limit = ?, cat_id = ?, status = ?, inflight_xs_novel_id = ? WHERE id = ?",
                rowPhase, inflightRow, nextRowIndex, rowCount, sourceId, batchLimit, catId, ST_RUNNING, inflightXsNovelId,
                CHECKPOINT_PK);
        } catch (Exception e) {
            log.warn("hotIngest: save sub-phase failed: {}", e.getMessage());
        }
    }

    private void persistCheckpointStop(int nextRowIndex, int rowCount, int sourceId, int batchLimit, int catId,
        String rowPhase, int inflightRow, Integer inflightXsNovelId) {
        try {
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET next_row_index = ?, row_count = ?, source_id = ?, batch_limit = ?, cat_id = ?, status = ?, row_phase = ?, inflight_row_index = ?, inflight_xs_novel_id = ? WHERE id = ?",
                nextRowIndex, rowCount, sourceId, batchLimit, catId, ST_STOPPED, rowPhase, inflightRow, inflightXsNovelId,
                CHECKPOINT_PK);
        } catch (Exception e) {
            log.warn("hotIngest: persist checkpoint STOPPED failed: {}", e.getMessage());
        }
    }

    private void markCheckpointDone() {
        try {
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET status = ?, next_row_index = row_count, row_phase = ?, inflight_row_index = NULL, inflight_xs_novel_id = NULL WHERE id = ?",
                ST_DONE, PHS_LIST, CHECKPOINT_PK);
        } catch (Exception e) {
            log.warn("hotIngest: mark checkpoint DONE failed: {}", e.getMessage());
        }
    }

    private void abandonCheckpoint(String reason) {
        try {
            ensureCheckpointRowExists();
            primaryJdbcTemplate.update(
                "UPDATE crawl_hot_ingest_checkpoint SET source_id = NULL, batch_limit = 0, cat_id = 0, next_row_index = 0, row_count = 0, status = ?, row_phase = ?, inflight_row_index = NULL, inflight_xs_novel_id = NULL WHERE id = ?",
                ST_DONE, PHS_LIST, CHECKPOINT_PK);
            log.info("hotIngest: checkpoint abandoned ({})", reason);
        } catch (Exception e) {
            log.warn("hotIngest: abandon checkpoint failed: {}", e.getMessage());
        }
    }

    private static String findSourceBookIdExactTitle(String html, String legacyTitle, Pattern entryPat) {
        String expect = legacyTitle.trim();
        Matcher m = entryPat.matcher(html);
        while (m.find()) {
            String title = StringUtils.trimToEmpty(m.group(2));
            if (expect.equals(title)) {
                return StringUtils.trimToNull(m.group(1));
            }
        }
        return null;
    }

    private static String snapshotNpSourcePicUrl(Book np) {
        if (np == null) {
            return null;
        }
        String u = StringUtils.trimToNull(np.getPicUrl());
        if (!CrawlBookPicPersistService.isRemoteHttpCoverUrl(u)) {
            return null;
        }
        return StringUtils.left(u, 2048);
    }

    private void upsertMapAfterHotIngest(long npBookId, int xsNovelId, long numAllvisit, Integer orderId, int hotRank,
        String searchKey, String npSourcePicUrl) {
        String key = searchKey == null ? null : StringUtils.left(searchKey, 512);
        try {
            int u = primaryJdbcTemplate.update(
                "UPDATE crawl_xiaoshuo_novel_map SET xs_novel_id = ?, xs_num_allvisit = ?, xs_order_id = ?, "
                    + "xs_hot_rank = ?, xs_search_key = ?, "
                    + "np_source_pic_url = COALESCE(NULLIF(TRIM(np_source_pic_url), ''), ?) WHERE np_book_id = ?",
                xsNovelId, numAllvisit, orderId, hotRank, key, npSourcePicUrl, npBookId);
            if (u == 0) {
                primaryJdbcTemplate.update(
                    "INSERT INTO crawl_xiaoshuo_novel_map (np_book_id, xs_novel_id, cover_downloaded, xs_num_allvisit, "
                        + "xs_order_id, xs_hot_rank, xs_search_key, np_source_pic_url) VALUES (?, ?, 0, ?, ?, ?, ?, ?)",
                    npBookId, xsNovelId, numAllvisit, orderId, hotRank, key, npSourcePicUrl);
            }
        } catch (Exception e) {
            log.warn("hotIngest: upsert crawl_xiaoshuo_novel_map failed npBookId={}: {}", npBookId, e.getMessage());
        }
    }

    private static String quoteIdentifier(String raw) {
        if (raw == null || !raw.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '_')) {
            throw new IllegalArgumentException("illegal legacy schema: " + raw);
        }
        return "`" + raw + "`";
    }

    private record LegacyHotRow(int xsNovelId, String novelName, long numAllvisit, Integer orderId, String authorName) {
    }

    private record HotIngestCheckpoint(Integer sourceId, int batchLimit, int catId, int nextRowIndex, int rowCount,
        String status, String rowPhase, Integer inflightRowIndex, Integer inflightXsNovelId) {
    }
}
