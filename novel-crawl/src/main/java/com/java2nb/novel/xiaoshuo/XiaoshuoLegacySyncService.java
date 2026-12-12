package com.java2nb.novel.xiaoshuo;

import com.java2nb.novel.crawlpic.CrawlBookPicPersistService;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.BookIndex;
import com.java2nb.novel.mapper.BookIndexDynamicSqlSupport;
import com.java2nb.novel.mapper.CrawlBookIndexMapper;
import com.java2nb.novel.mapper.CrawlBookMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.mybatis.dynamic.sql.render.RenderingStrategies;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.java2nb.novel.mapper.BookIndexDynamicSqlSupport.bookIndex;
import static org.mybatis.dynamic.sql.SqlBuilder.isEqualTo;
import static org.mybatis.dynamic.sql.select.SelectDSL.select;

/**
 * 将 novel_plus 中的书籍与目录同步到 xiaoshuodb（异步执行，与主库事务解耦）。
 * <p>老书（老库已命中 novel）：默认仅增量插入新章节行，避免每次全删全插；新书仍全量写入。</p>
 */
@Service
@ConditionalOnProperty(prefix = "xiaoshuodb.sync", name = "enabled", havingValue = "true")
@Slf4j
public class XiaoshuoLegacySyncService {

    /** 老站 {@code novel.name} 为 varchar(20)（按 Unicode 码点截断） */
    private static final int LEGACY_NOVEL_NAME_MAX_CODE_POINTS = 20;

    /** 从 chapter.note 中解析 novel_plus.book_index.id，形如 .../book/{npBookId}/{indexId}.html */
    private static final Pattern LEGACY_CHAPTER_NOTE_INDEX_ID = Pattern.compile("/book/\\d+/(\\d+)\\.html\\s*$");

    private final XiaoshuodbSyncProperties properties;
    private final CrawlBookMapper bookMapper;
    private final CrawlBookIndexMapper bookIndexMapper;
    private final JdbcTemplate xiaoshuoJdbc;
    private final TransactionTemplate xiaoshuoTx;
    private final CoalescingBookSyncScheduler syncScheduler;
    private final JdbcTemplate primaryJdbcTemplate;

    public XiaoshuoLegacySyncService(XiaoshuodbSyncProperties properties, CrawlBookMapper bookMapper,
        CrawlBookIndexMapper bookIndexMapper,
        @Qualifier("xiaoshuoLegacyJdbcTemplate") JdbcTemplate xiaoshuoJdbc,
        @Qualifier("xiaoshuoLegacyTransactionTemplate") TransactionTemplate xiaoshuoTx,
        @Qualifier("xiaoshuoLegacySyncScheduler") TaskScheduler xiaoshuoLegacySyncScheduler,
        @Qualifier("jdbcTemplate") JdbcTemplate primaryJdbcTemplate) {
        this.properties = properties;
        this.bookMapper = bookMapper;
        this.bookIndexMapper = bookIndexMapper;
        this.xiaoshuoJdbc = xiaoshuoJdbc;
        this.xiaoshuoTx = xiaoshuoTx;
        this.syncScheduler = new CoalescingBookSyncScheduler(xiaoshuoLegacySyncScheduler,
            Duration.ofMillis(Math.max(1000L, properties.getAsyncSyncIntervalMs())), this::doSyncNpBook);
        this.primaryJdbcTemplate = primaryJdbcTemplate;
    }

    /**
     * 主库提交成功后调用：合并同一本书的通知，按时间窗口异步同步。
     */
    public void scheduleSync(Long npBookId) {
        syncScheduler.schedule(npBookId);
    }

    void syncNpBook(Long npBookId) {
        syncScheduler.syncNow(npBookId);
    }

    private void doSyncNpBook(Long npBookId) {
        var bookOpt = MysqlReadRetry.execute("load book", npBookId,
            () -> bookMapper.selectByPrimaryKey(npBookId));
        if (bookOpt.isEmpty()) {
            log.warn("legacy: skip sync, book not found npBookId={}", npBookId);
            return;
        }
        Book book = bookOpt.get();
        if (StringUtils.isAnyBlank(book.getBookName(), book.getAuthorName())) {
            log.warn("legacy: skip sync, empty title or author npBookId={}", npBookId);
            return;
        }

        String schema = quoteIdentifier(properties.getLegacySchema());

        if (properties.isSkipIfAlreadyMapped() && properties.isPersistMapping()) {
            Integer mappedXsId = queryXsNovelIdIfNpBookAlreadyMapped(npBookId);
            if (mappedXsId != null) {
                log.info("legacy: skip sync, np_book_id already mapped npBookId={} xsNovelId={}", npBookId, mappedXsId);
                return;
            }
            if (properties.isSkipIfLegacyChapterNoteContainsNpBookUrl()) {
                Integer xsFromChapterNote = queryLegacyNovelIdByNpBookChapterNote(npBookId, schema);
                if (xsFromChapterNote != null) {
                    log.info(
                        "legacy: skip sync, legacy chapter note has new-site url + site_id marker npBookId={} xsNovelId={}",
                        npBookId, xsFromChapterNote);
                    persistMapping(npBookId, xsFromChapterNote);
                    return;
                }
            }
        }

        List<BookIndex> indices = MysqlReadRetry.execute("load chapter index", npBookId, () -> bookIndexMapper.selectMany(
            select(BookIndexDynamicSqlSupport.id, BookIndexDynamicSqlSupport.bookId,
                BookIndexDynamicSqlSupport.indexNum, BookIndexDynamicSqlSupport.indexName,
                BookIndexDynamicSqlSupport.wordCount, BookIndexDynamicSqlSupport.updateTime,
                BookIndexDynamicSqlSupport.createTime)
                .from(bookIndex)
                .where(BookIndexDynamicSqlSupport.bookId, isEqualTo(npBookId))
                .orderBy(BookIndexDynamicSqlSupport.indexNum)
                .build()
                .render(RenderingStrategies.MYBATIS3)));

        log.info("legacy: xiaoshuodb sync begin npBookId={} title={} chapters={}",
            npBookId, book.getBookName(), indices.size());
        int xsNovelId = Objects.requireNonNull(xiaoshuoTx.execute(status -> {
            NovelTarget target = resolveOrCreateNovelTarget(book, schema);
            applyNovelSourceAndChapters(target.insertedNewNovel(), target.novelId(), npBookId, book, indices, schema);
            return target.novelId();
        }));

        if (properties.isPersistMapping()) {
            persistMapping(npBookId, xsNovelId);
        }
        log.info("legacy: xiaoshuodb sync ok npBookId={} title={} xsNovelId={} chapters={}", npBookId,
            book.getBookName(), xsNovelId, indices.size());
    }

    private void persistMapping(long npBookId, int xsNovelId) {
        try {
            String schema = quoteIdentifier(properties.getLegacySchema());
            LegacyVisitSnapshot snap = loadLegacyVisitSnapshot(xsNovelId, schema);
            String picSnap = snapshotNpSourcePicUrlForMapping(npBookId);
            int updated = primaryJdbcTemplate.update(
                "UPDATE crawl_xiaoshuo_novel_map SET xs_novel_id = ?, xs_num_allvisit = ?, xs_order_id = ?, "
                    + "np_source_pic_url = COALESCE(NULLIF(TRIM(np_source_pic_url), ''), ?) WHERE np_book_id = ?",
                xsNovelId, snap.numAllvisit(), snap.orderId(), picSnap, npBookId);
            if (updated == 0) {
                primaryJdbcTemplate.update(
                    "INSERT INTO crawl_xiaoshuo_novel_map (np_book_id, xs_novel_id, cover_downloaded, xs_num_allvisit, "
                        + "xs_order_id, np_source_pic_url) VALUES (?, ?, 0, ?, ?, ?)",
                    npBookId, xsNovelId, snap.numAllvisit(), snap.orderId(), picSnap);
            }
        } catch (Exception e) {
            // 未建表时执行 doc/sql/20260412_crawl_xiaoshuo_novel_map.sql（novel_plus 库）
            log.warn(
                "legacy: persist crawl_xiaoshuo_novel_map failed npBookId={} (run doc/sql/20260412_crawl_xiaoshuo_novel_map.sql on novel_plus): {}",
                npBookId, e.getMessage());
        }
    }

    /**
     * 从主库 {@code book.pic_url} 取可下载的源站封面快照写入映射表；仅当为 http(s) 远程时返回。
     */
    private String snapshotNpSourcePicUrlForMapping(long npBookId) {
        return bookMapper.selectByPrimaryKey(npBookId)
            .map(b -> {
                String u = StringUtils.trimToNull(b.getPicUrl());
                if (!CrawlBookPicPersistService.isRemoteHttpCoverUrl(u)) {
                    return null;
                }
                return StringUtils.left(u, 2048);
            })
            .orElse(null);
    }

    private LegacyVisitSnapshot loadLegacyVisitSnapshot(int xsNovelId, String schema) {
        try {
            List<LegacyVisitSnapshot> rows = xiaoshuoJdbc.query(
                "SELECT num_allvisit, order_id FROM " + schema + ".novel WHERE id = ? LIMIT 1",
                (rs, i) -> {
                    Long visits = null;
                    long v = rs.getLong("num_allvisit");
                    if (!rs.wasNull()) {
                        visits = v;
                    }
                    Integer orderId = null;
                    int o = rs.getInt("order_id");
                    if (!rs.wasNull()) {
                        orderId = o;
                    }
                    return new LegacyVisitSnapshot(visits, orderId);
                },
                xsNovelId);
            return rows.isEmpty() ? new LegacyVisitSnapshot(null, null) : rows.get(0);
        } catch (Exception e) {
            log.debug("legacy: load novel visit snapshot failed xsNovelId={}: {}", xsNovelId, e.getMessage());
            return new LegacyVisitSnapshot(null, null);
        }
    }

    /** 老站 {@code novel} 访问量与章节序占位，写入映射表。 */
    private record LegacyVisitSnapshot(Long numAllvisit, Integer orderId) {
    }

    /**
     * 主库映射表是否已有该 novel_plus 书籍（需 persist-mapping 且已建表）。
     *
     * @return 已存在且 {@code xs_novel_id} 为正数时返回老站 {@code novel.id}；无行、为 NULL、或 {@code xs_novel_id<=0}
     *         （封面占位行，见 {@link com.java2nb.novel.crawlpic.CrawlBookPicPersistService}）时返回 {@code null}（继续同步）。
     */
    private Integer queryXsNovelIdIfNpBookAlreadyMapped(long npBookId) {
        try {
            List<Integer> rows = primaryJdbcTemplate.query(
                "SELECT xs_novel_id FROM crawl_xiaoshuo_novel_map WHERE np_book_id = ? LIMIT 1",
                (rs, i) -> {
                    int v = rs.getInt(1);
                    if (rs.wasNull() || v <= 0) {
                        return null;
                    }
                    return v;
                },
                npBookId);
            if (rows.isEmpty()) {
                return null;
            }
            return rows.get(0);
        } catch (Exception e) {
            log.warn("legacy: query crawl_xiaoshuo_novel_map failed npBookId={}, continue sync: {}", npBookId,
                e.getMessage());
            return null;
        }
    }

    /**
     * 在老站 {@code chapter_0..99} 中探测：是否已有 {@code site_id = siteId} 且 {@code note} 含新站阅读前缀与
     * {@code /book/{np_book_id}/}（与写入章节 note 的规则一致），用于无映射行时识别「已同步过」。
     */
    private Integer queryLegacyNovelIdByNpBookChapterNote(long npBookId, String schema) {
        int siteId = properties.getSiteId();
        String slashBookMarker = "/book/" + npBookId + "/";
        String hostLike = legacyChapterNoteHostLikePattern();
        if (hostLike == null) {
            return null;
        }
        for (int t = 0; t < 100; t++) {
            String table = schema + ".chapter_" + t;
            try {
                List<Integer> ids = xiaoshuoJdbc.query(
                    "SELECT novel_id FROM " + table + " WHERE site_id = ? AND type = 100 AND note LIKE ? AND note LIKE ? LIMIT 1",
                    (rs, i) -> rs.getInt(1),
                    siteId, "%" + slashBookMarker + "%", hostLike);
                if (!ids.isEmpty()) {
                    return ids.get(0);
                }
            } catch (Exception e) {
                log.trace("legacy: probe chapter_{} failed: {}", t, e.getMessage());
            }
        }
        return null;
    }

    /** 供 {@code note LIKE ?} 使用，与 {@link #normalizedReadPrefix()} 同源（新站域名/协议）。 */
    private String legacyChapterNoteHostLikePattern() {
        String prefix = normalizedReadPrefix().trim();
        if (StringUtils.isBlank(prefix) || prefix.length() < 8) {
            return null;
        }
        String core = prefix.endsWith("/") ? prefix.substring(0, prefix.length() - 1) : prefix;
        return "%" + core + "%";
    }

    private NovelTarget resolveOrCreateNovelTarget(Book book, String schema) {
        List<Integer> matched = xiaoshuoJdbc.query(
            "SELECT n.id FROM " + schema + ".novel n "
                + "INNER JOIN " + schema + ".author au ON au.id = n.author_id "
                + "WHERE n.name COLLATE utf8mb4_unicode_ci = ? COLLATE utf8mb4_unicode_ci "
                + "AND au.name COLLATE utf8mb4_unicode_ci = ? COLLATE utf8mb4_unicode_ci "
                + "LIMIT 3",
            (rs, i) -> rs.getInt(1),
            book.getBookName(), book.getAuthorName());
        if (matched.size() > 1) {
            log.warn("legacy: multiple novels matched name+author, using first id={} book={}",
                matched.get(0), book.getBookName());
        }
        if (!matched.isEmpty()) {
            return new NovelTarget(matched.get(0), false);
        }
        return new NovelTarget(insertNovel(book, schema), true);
    }

    /** {@code insertedNewNovel}=true 表示本事务内刚 INSERT 老库 novel；false 表示命中已存在老书。 */
    private record NovelTarget(int novelId, boolean insertedNewNovel) {
    }

    /** 老库 novel 上已记录的末章 order_id 与章名（用于与 novel_plus 对比以跳过章节表扫描）。 */
    private record LegacyNovelLastChapter(Integer lastChapterOrderId, String lastChapterName) {
    }

    /** 老库 chapter_* 在 note 前缀下的行数与最大 order_id（与 novel 末章、目录条数交叉校验）。 */
    private record LegacyChapterTableTail(Integer maxOrderId, int matchingRowCount) {
    }

    private int insertNovel(Book book, String schema) {
        XiaoshuodbSyncProperties.NovelInsertDefaults d = properties.getNovelDefaults();
        int authorId = resolveOrInsertAuthorId(book.getAuthorName(), schema);
        long postSec = toEpochSeconds(book.getCreateTime());
        long lastUpSec = toEpochSeconds(book.getUpdateTime() != null ? book.getUpdateTime() : book.getCreateTime());
        int numWords = book.getWordCount() == null ? 0 : book.getWordCount();
        int numAllVisit = clampLongToInt(book.getVisitCount(), d.getNumAllvisit());
        int numComment = book.getCommentCount() == null ? d.getNumComment() : book.getCommentCount();
        int numStarScore = scoreToLegacyStar(book.getScore(), d.getNumStarScore());
        int isOver = resolveIsOver(book, d.getIsOver());
        int novelStatus = book.getStatus() == null ? d.getStatus() : book.getStatus().intValue();
        int novelType = resolveNovelType(book, d.getType());
        String caption = truncate(StringUtils.defaultString(book.getCatName(), d.getCaption()), 200);
        CategoryPick cat = pickCategories(book);
        String legacyName = truncateBookNameForLegacy(book.getBookName());
        String pinyinVal = truncate(resolvePinyinForLegacy(book, d), 100);

        GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
        String sql = "INSERT INTO " + schema + ".novel ("
            + "`name`,`pinyin`,`cover`,`caption`,`intro`,`author_id`,`channel_id`,`category_id`,`sub_category_id`,"
            + "`is_over`,`push_id`,`order_id`,`source_id`,`postdate`,`last_update`,`last_chapter_id`,`last_chapter_name`,`num_words`,"
            + "`num_allvisit`,`num_monthvisit`,`num_weekvisit`,`num_dayvisit`,`num_vote`,`num_monthvote`,`num_weekvote`,`num_dayvote`,`num_down`,"
            + "`num_mark`,`num_monthmark`,`num_weekmark`,`num_daymark`,`num_comment`,`num_star_score`,`num_star_time`,`status`,`type`"
            + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

        xiaoshuoJdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            int i = 1;
            ps.setString(i++, legacyName);
            ps.setString(i++, pinyinVal);
            ps.setString(i++, truncate(StringUtils.defaultString(book.getPicUrl()), 200));
            ps.setString(i++, caption);
            ps.setString(i++, truncate(StringUtils.defaultString(book.getBookDesc(), ""), 60000));
            ps.setInt(i++, authorId);
            ps.setInt(i++, cat.channelId());
            ps.setInt(i++, cat.categoryId());
            ps.setInt(i++, cat.subCategoryId());
            ps.setInt(i++, isOver);
            ps.setInt(i++, d.getPushId());
            ps.setInt(i++, d.getOrderId());
            ps.setInt(i++, d.getSourceId());
            ps.setLong(i++, postSec);
            ps.setLong(i++, lastUpSec);
            ps.setObject(i++, null);
            ps.setString(i++, "");
            ps.setInt(i++, numWords);
            ps.setInt(i++, numAllVisit);
            ps.setInt(i++, numAllVisit);
            ps.setInt(i++, numAllVisit);
            ps.setInt(i++, numAllVisit);
            ps.setInt(i++, d.getNumVote());
            ps.setInt(i++, d.getNumMonthvote());
            ps.setInt(i++, d.getNumWeekvote());
            ps.setInt(i++, d.getNumDayvote());
            ps.setInt(i++, d.getNumDown());
            ps.setInt(i++, d.getNumMark());
            ps.setInt(i++, d.getNumMonthmark());
            ps.setInt(i++, d.getNumWeekmark());
            ps.setInt(i++, d.getNumDaymark());
            ps.setInt(i++, numComment);
            ps.setInt(i++, numStarScore);
            ps.setInt(i++, d.getNumStarTime());
            ps.setInt(i++, novelStatus);
            ps.setInt(i++, novelType);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("novel insert failed, no generated key");
        }
        return key.intValue();
    }

    private int resolveOrInsertAuthorId(String authorName, String schema) {
        List<Integer> ids = xiaoshuoJdbc.query(
            "SELECT id FROM " + schema + ".author WHERE name COLLATE utf8mb4_unicode_ci = ? COLLATE utf8mb4_unicode_ci LIMIT 1",
            (rs, row) -> rs.getInt(1),
            authorName);
        if (!ids.isEmpty()) {
            return ids.get(0);
        }
        GeneratedKeyHolder keyHolder = new GeneratedKeyHolder();
        xiaoshuoJdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                "INSERT INTO " + schema + ".author (`name`) VALUES (?)",
                Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, authorName);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("author insert failed");
        }
        return key.intValue();
    }

    private void applyNovelSourceAndChapters(boolean insertedNewNovel, int novelId, Long npBookId, Book book,
        List<BookIndex> indices, String schema) {
        int siteId = properties.getSiteId();
        int orderCount = indices.size();

        xiaoshuoJdbc.update("DELETE FROM " + schema + ".source WHERE novel_id = ? AND site_id = ?", novelId, siteId);

        String fromSign = StringUtils.isNotBlank(book.getCrawlBookId())
            ? StringUtils.trim(book.getCrawlBookId())
            : String.valueOf(book.getId());
        long bookTs = toEpochSeconds(book.getUpdateTime() != null ? book.getUpdateTime() : book.getCreateTime());
        String lastSign = String.valueOf(bookTs);
        xiaoshuoJdbc.update(
            "INSERT INTO " + schema + ".source (novel_id, site_id, from_sign, last_sign, datetime, order_id) VALUES (?,?,?,?, UNIX_TIMESTAMP(), ?)",
            novelId, siteId, fromSign, lastSign, orderCount);

        int mod = Math.floorMod(novelId, 100);
        String chapterTable = schema + ".chapter_" + mod;
        String readPrefix = normalizedReadPrefix();
        String likePat = readPrefix + "book/" + npBookId + "/%";

        boolean incremental = !insertedNewNovel && properties.isIncrementalChapterSync();
        if (!incremental) {
            // 全量：删掉本站来源下该 np 书的所有章节行再按 novel_plus 目录重写
            xiaoshuoJdbc.update(
                "DELETE FROM " + chapterTable + " WHERE novel_id = ? AND type = 100 AND note LIKE ?",
                novelId, likePat);
            insertLegacyChapters(chapterTable, novelId, siteId, npBookId, indices, readPrefix);
        } else {
            // 增量：仅插入老库中尚不存在的章节（note 对应的主库 book_index.id）
            boolean skippedProbe = properties.isSkipIncrementalChapterScanWhenNovelLastChapterMatches()
                && incrementalChapterProbeSkippable(novelId, schema, indices, book, chapterTable, likePat);
            List<BookIndex> toAppend = new ArrayList<>();
            if (!skippedProbe) {
                Set<Long> existingNpIndexIds = loadLegacyChapterNpIndexIds(novelId, chapterTable, likePat);
                for (BookIndex bi : indices) {
                    if (bi.getId() != null && !existingNpIndexIds.contains(bi.getId())) {
                        toAppend.add(bi);
                    }
                }
                if (!toAppend.isEmpty()) {
                    insertLegacyChapters(chapterTable, novelId, siteId, npBookId, toAppend, readPrefix);
                }
            }
            log.info(
                "legacy: incremental chapters novelId={} npBookId={} appended={} totalIndices={} skippedProbe={}",
                novelId, npBookId, toAppend.size(), indices.size(), skippedProbe);
        }

        long lastUpSec = toEpochSeconds(book.getUpdateTime() != null ? book.getUpdateTime() : book.getCreateTime());
        String lastChapterName = resolveLastChapterNameForLegacyUpdate(indices, book);

        if (!insertedNewNovel) {
            if (!indices.isEmpty()) {
                // 增量/全量写入章节后，用 chapter_* 中 MAX(order_id) 对齐 novel 末章与 order_id
                xiaoshuoJdbc.update(
                    "UPDATE " + schema + ".novel n JOIN (SELECT MAX(order_id) mo FROM " + chapterTable + " WHERE novel_id = ?) t ON 1=1 "
                        + "SET n.source_id = ?, n.order_id = COALESCE(t.mo, n.order_id), "
                        + "n.last_update = ?, n.last_chapter_id = COALESCE(t.mo, n.last_chapter_id), n.last_chapter_name = ?, "
                        + "n.num_words = COALESCE(?, n.num_words) "
                        + "WHERE n.id = ?",
                    novelId, siteId, lastUpSec, lastChapterName, book.getWordCount(), novelId);
            } else {
                xiaoshuoJdbc.update(
                    "UPDATE " + schema + ".novel SET source_id = ?, last_update = ?, last_chapter_name = ? WHERE id = ?",
                    siteId, lastUpSec, lastChapterName, novelId);
            }
            return;
        }

        XiaoshuodbSyncProperties.NovelInsertDefaults d = properties.getNovelDefaults();
        int authorId = resolveOrInsertAuthorId(book.getAuthorName(), schema);
        CategoryPick cat = pickCategories(book);
        String legacyName = truncateBookNameForLegacy(book.getBookName());
        long postSec = toEpochSeconds(book.getCreateTime());
        int numWords = book.getWordCount() == null ? 0 : book.getWordCount();
        int numAllVisit = clampLongToInt(book.getVisitCount(), d.getNumAllvisit());
        int numComment = book.getCommentCount() == null ? d.getNumComment() : book.getCommentCount();
        int numStarScore = scoreToLegacyStar(book.getScore(), d.getNumStarScore());
        int isOver = resolveIsOver(book, d.getIsOver());
        int novelStatus = book.getStatus() == null ? d.getStatus() : book.getStatus().intValue();
        int novelType = resolveNovelType(book, d.getType());
        String cover = truncate(StringUtils.defaultString(book.getPicUrl()), 200);
        String intro = truncate(StringUtils.defaultString(book.getBookDesc(), ""), 60000);
        String caption = truncate(StringUtils.defaultString(book.getCatName(), d.getCaption()), 200);

        if (!indices.isEmpty()) {
            xiaoshuoJdbc.update(
                "UPDATE " + schema + ".novel n JOIN (SELECT MAX(order_id) mo FROM " + chapterTable + " WHERE novel_id = ?) t ON 1=1 "
                    + "SET n.author_id = ?, n.name = ?, n.channel_id = ?, n.category_id = ?, n.sub_category_id = ?, "
                    + "n.source_id = ?, n.order_id = COALESCE(t.mo, n.order_id), "
                    + "n.postdate = ?, n.last_update = ?, n.num_words = ?, n.num_allvisit = ?, "
                    + "n.num_monthvisit = ?, n.num_weekvisit = ?, n.num_dayvisit = ?, n.num_comment = ?, "
                    + "n.num_star_score = ?, n.is_over = ?, n.status = ?, n.type = ?, "
                    + "n.cover = ?, n.intro = ?, n.caption = ?, "
                    + "n.last_chapter_id = COALESCE(t.mo, n.last_chapter_id), n.last_chapter_name = ? "
                    + "WHERE n.id = ?",
                novelId,
                authorId, legacyName, cat.channelId(), cat.categoryId(), cat.subCategoryId(),
                siteId,
                postSec, lastUpSec, numWords, numAllVisit,
                numAllVisit, numAllVisit, numAllVisit,
                numComment, numStarScore,
                isOver, novelStatus, novelType,
                cover, intro, caption,
                lastChapterName,
                novelId);
        } else {
            xiaoshuoJdbc.update(
                "UPDATE " + schema + ".novel SET author_id = ?, name = ?, channel_id = ?, category_id = ?, sub_category_id = ?, "
                    + "source_id = ?, order_id = ?, postdate = ?, last_update = ?, "
                    + "num_words = ?, num_allvisit = ?, num_monthvisit = ?, num_weekvisit = ?, num_dayvisit = ?, "
                    + "num_comment = ?, num_star_score = ?, is_over = ?, status = ?, type = ?, "
                    + "cover = ?, intro = ?, caption = ?, last_chapter_name = ? WHERE id = ?",
                authorId, legacyName, cat.channelId(), cat.categoryId(), cat.subCategoryId(),
                siteId, orderCount,
                postSec, lastUpSec, numWords, numAllVisit,
                numAllVisit, numAllVisit, numAllVisit,
                numComment, numStarScore,
                isOver, novelStatus, novelType,
                cover, intro, caption, lastChapterName,
                novelId);
        }
    }

    /** 按 novel_plus 目录全量写入老库 chapter_*（调用前已按需 DELETE 旧行）。 */
    private void insertLegacyChapters(String chapterTable, int novelId, int siteId, Long npBookId,
        List<BookIndex> indices, String readPrefix) {
        String insertChapter = "INSERT INTO " + chapterTable
            + " (`order_id`,`novel_id`,`site_id`,`name`,`note`,`time`,`type`) VALUES (?,?,?,?,?,?,100)";
        int n = indices.size();
        int k = 0;
        for (BookIndex bi : indices) {
            k++;
            String note = readPrefix + "book/" + npBookId + "/" + bi.getId() + ".html";
            long chapterTs = toEpochSeconds(bi.getUpdateTime() != null ? bi.getUpdateTime() : bi.getCreateTime());
            xiaoshuoJdbc.update(insertChapter,
                bi.getIndexNum() + 1,
                novelId,
                siteId,
                bi.getIndexName(),
                note,
                chapterTs);
            if (k == 1 || k == n || (k % 200 == 0)) {
                log.info("legacy: chapter insert progress novelId={} npBookId={} {}/{}", novelId, npBookId, k, n);
            }
        }
    }

    /**
     * 两种判定<strong>同时</strong>成立才跳过 {@link #loadLegacyChapterNpIndexIds}：
     * <ol>
     *   <li>{@code novel.last_chapter_id} / {@code last_chapter_name} 与 novel_plus 末章一致；</li>
     *   <li>{@code chapter_*} 在同 note 前缀下 {@code MAX(order_id)}、{@code COUNT(*)} 与主库目录条数及末章 order 一致。</li>
     * </ol>
     * 仍无法发现「仅改中间章且未动末章与行数」的边界情况，此时请关闭配置项强制扫描。
     */
    private boolean incrementalChapterProbeSkippable(int novelId, String schema, List<BookIndex> indices, Book book,
        String chapterTable, String likePat) {
        if (indices.isEmpty()) {
            return false;
        }
        BookIndex last = indices.get(indices.size() - 1);
        if (last.getIndexNum() == null) {
            return false;
        }
        int expectedOrderId = last.getIndexNum() + 1;
        int expectedCount = indices.size();
        if (!novelLastChapterHeaderMatchesNp(novelId, schema, indices, book, expectedOrderId)) {
            return false;
        }
        return legacyChapterTableTailMatchesNp(novelId, chapterTable, likePat, expectedOrderId, expectedCount);
    }

    /** 判定一：老库 {@code novel} 末章字段与主库一致。 */
    private boolean novelLastChapterHeaderMatchesNp(int novelId, String schema, List<BookIndex> indices, Book book,
        int expectedOrderId) {
        LegacyNovelLastChapter legacy = loadLegacyNovelLastChapter(novelId, schema);
        if (legacy == null || legacy.lastChapterOrderId == null || legacy.lastChapterOrderId != expectedOrderId) {
            return false;
        }
        String expectedName = resolveLastChapterNameForLegacyUpdate(indices, book);
        String legacyName = StringUtils.trimToEmpty(StringUtils.defaultString(legacy.lastChapterName, ""));
        return Objects.equals(expectedName, legacyName);
    }

    /** 判定二：老库 {@code chapter_*} 聚合与主库目录规模、末章 order 一致。 */
    private boolean legacyChapterTableTailMatchesNp(int novelId, String chapterTable, String likePat,
        int expectedOrderId, int expectedCount) {
        List<LegacyChapterTableTail> rows = xiaoshuoJdbc.query(
            "SELECT MAX(order_id) AS mo, COUNT(*) AS cnt FROM " + chapterTable
                + " WHERE novel_id = ? AND type = 100 AND note LIKE ?",
            (rs, i) -> {
                int maxVal = rs.getInt(1);
                Integer mo = rs.wasNull() ? null : maxVal;
                return new LegacyChapterTableTail(mo, rs.getInt(2));
            },
            novelId, likePat);
        if (rows.isEmpty()) {
            return false;
        }
        LegacyChapterTableTail t = rows.get(0);
        return t.maxOrderId != null
            && t.maxOrderId == expectedOrderId
            && t.matchingRowCount == expectedCount;
    }

    private LegacyNovelLastChapter loadLegacyNovelLastChapter(int novelId, String schema) {
        List<LegacyNovelLastChapter> rows = xiaoshuoJdbc.query(
            "SELECT last_chapter_id, last_chapter_name FROM " + schema + ".novel WHERE id = ? LIMIT 1",
            (rs, i) -> {
                int idVal = rs.getInt(1);
                Integer orderId = rs.wasNull() ? null : idVal;
                return new LegacyNovelLastChapter(orderId, rs.getString(2));
            },
            novelId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 与 {@code applyNovelSourceAndChapters} 写入 {@code novel.last_chapter_name} 的规则一致。 */
    private static String resolveLastChapterNameForLegacyUpdate(List<BookIndex> indices, Book book) {
        if (!indices.isEmpty()) {
            BookIndex last = indices.get(indices.size() - 1);
            return StringUtils.defaultString(truncate(last.getIndexName(), 100), "");
        }
        if (StringUtils.isNotBlank(book.getLastIndexName())) {
            return truncate(book.getLastIndexName(), 100);
        }
        return "";
    }

    /** 已写入老库的章节对应主库 book_index.id（从 note URL 解析）。 */
    private Set<Long> loadLegacyChapterNpIndexIds(int novelId, String chapterTable, String likePat) {
        List<String> notes = xiaoshuoJdbc.query(
            "SELECT note FROM " + chapterTable + " WHERE novel_id = ? AND type = 100 AND note LIKE ?",
            (rs, row) -> rs.getString(1),
            novelId, likePat);
        Set<Long> ids = new HashSet<>();
        for (String note : notes) {
            if (StringUtils.isBlank(note)) {
                continue;
            }
            Matcher m = LEGACY_CHAPTER_NOTE_INDEX_ID.matcher(note.trim());
            if (m.find()) {
                ids.add(Long.parseLong(m.group(1)));
            }
        }
        return ids;
    }

    private CategoryPick pickCategories(Book book) {
        XiaoshuodbSyncProperties.NovelInsertDefaults d = properties.getNovelDefaults();
        int channelId = d.getChannelId();
        int categoryId = d.getCategoryId();
        int subCatId = d.getSubCategoryId();
        var catRule = properties.findMappingByCatId(book.getCatId());
        if (catRule.isPresent()) {
            XiaoshuodbSyncProperties.CatMappingRule r = catRule.get();
            channelId = r.getChannelId();
            categoryId = r.getCategoryId();
            if (r.getSubCategoryId() != null) {
                subCatId = r.getSubCategoryId();
            }
        } else if (book.getWorkDirection() != null) {
            channelId = book.getWorkDirection().intValue() == 1 ? 2 : 1;
        }
        return new CategoryPick(channelId, categoryId, subCatId);
    }

    /**
     * 与 {@code novel-defaults.pinyin} 二选一：未配置时用 {@code np}{@code novel_plus.book.id}，避免老库 {@code pinyin} 唯一索引冲突。
     */
    private String resolvePinyinForLegacy(Book book, XiaoshuodbSyncProperties.NovelInsertDefaults d) {
        if (StringUtils.isNotBlank(d.getPinyin())) {
            return d.getPinyin();
        }
        return "np" + book.getId();
    }

    private static String truncateBookNameForLegacy(String bookName) {
        if (StringUtils.isBlank(bookName)) {
            return "";
        }
        int max = LEGACY_NOVEL_NAME_MAX_CODE_POINTS;
        if (bookName.codePointCount(0, bookName.length()) <= max) {
            return bookName;
        }
        int end = bookName.offsetByCodePoints(0, max);
        return bookName.substring(0, end);
    }

    private record CategoryPick(int channelId, int categoryId, int subCategoryId) {
    }

    private static long toEpochSeconds(java.util.Date d) {
        if (d == null) {
            return System.currentTimeMillis() / 1000;
        }
        return d.getTime() / 1000;
    }

    private String normalizedReadPrefix() {
        String p = properties.getReadUrlPrefix();
        if (StringUtils.isBlank(p)) {
            return "https://xiaoweinovel.com/";
        }
        return p.endsWith("/") ? p : p + "/";
    }

    private static String quoteIdentifier(String raw) {
        Objects.requireNonNull(raw, "legacySchema");
        if (!raw.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '_')) {
            throw new IllegalArgumentException("illegal legacy schema: " + raw);
        }
        return "`" + raw + "`";
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        if (s.length() <= maxLen) {
            return s;
        }
        return s.substring(0, maxLen);
    }

    /** novel_plus.book_status：0 连载 → is_over=0；1 完本 → is_over=1；其它用配置默认 */
    private static int resolveIsOver(Book book, int defaultIsOver) {
        if (book.getBookStatus() == null) {
            return defaultIsOver;
        }
        return book.getBookStatus().intValue() == 1 ? 1 : 0;
    }

    /** 老库 type：is_vip=1 视为收费 type=1，否则用配置 */
    private static int resolveNovelType(Book book, int defaultType) {
        if (book.getIsVip() != null && book.getIsVip() != 0) {
            return 1;
        }
        return defaultType;
    }

    private static int scoreToLegacyStar(Float score, int defaultScore) {
        if (score == null) {
            return defaultScore;
        }
        return Math.min(999999999, Math.max(0, Math.round(score * 10)));
    }

    private static int clampLongToInt(Long value, int defaultIfNull) {
        if (value == null) {
            return defaultIfNull;
        }
        if (value > Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        if (value < Integer.MIN_VALUE) {
            return Integer.MIN_VALUE;
        }
        return value.intValue();
    }
}
