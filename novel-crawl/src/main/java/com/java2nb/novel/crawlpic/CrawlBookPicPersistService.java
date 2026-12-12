package com.java2nb.novel.crawlpic;

import com.aliyun.oss.OSSClient;
import com.aliyun.oss.model.CannedAccessControlList;
import com.aliyun.oss.model.CreateBucketRequest;
import com.aliyun.oss.model.PutObjectRequest;
import com.aliyun.oss.model.PutObjectResult;
import com.java2nb.novel.core.utils.FileUtil;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.mapper.CrawlBookMapper;
import com.java2nb.novel.utils.Constants;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.mybatis.dynamic.sql.render.RenderingStrategies;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static com.java2nb.novel.mapper.BookDynamicSqlSupport.book;
import static com.java2nb.novel.mapper.BookDynamicSqlSupport.id;
import static com.java2nb.novel.mapper.BookDynamicSqlSupport.picUrl;
import static com.java2nb.novel.mapper.BookDynamicSqlSupport.updateTime;
import static org.mybatis.dynamic.sql.SqlBuilder.isEqualTo;
import static org.mybatis.dynamic.sql.update.UpdateDSL.update;

/**
 * 采集主库事务提交后：若 {@code pic.save.type=2}，将网络封面转存为本地 {@code /localPic/} 或 OSS（与 front 行为一致）。
 * <p>若 {@code crawl_xiaoshuo_novel_map} 已有该行且 {@code cover_downloaded=1}，异步任务开头即跳过下载（表结构见 doc/sql/20260412_crawl_xiaoshuo_novel_map.sql；无映射行时仍会下载）。</p>
 * <p>封面成功后若无映射行，会插入 {@code xs_novel_id=0} 的占位行（仅表示封面已处理），老库同步仍按正数 {@code xs_novel_id} 判定是否已映射。</p>
 * <p>仅当映射表 {@code cover_downloaded} 非成功（非 1）时才尝试转存。此时优先使用 {@code np_source_pic_url} 作为下载源，若无可用远程地址再回退 {@code book.pic_url}（不在此先判断 book 是否为远程）。</p>
 */
@Service
@ConditionalOnProperty(prefix = "pic.save", name = "type", havingValue = "2")
@Slf4j
public class CrawlBookPicPersistService {

    private static final String DEFAULT_COVER = "/images/default.gif";

    /** 映射表尚无老站 novel.id 时占位；{@link com.java2nb.novel.xiaoshuo.XiaoshuoLegacySyncService} 查询映射时忽略小于等于 0 的值。 */
    private static final int XS_NOVEL_ID_COVER_ONLY_PLACEHOLDER = 0;

    private final CrawlPicSaveProperties picSaveProperties;
    private final CrawlBookMapper bookMapper;
    private final NovelFileOssProperties ossProperties;
    private final ThreadPoolTaskExecutor crawlBookPicPersistExecutor;
    private final JdbcTemplate jdbcTemplate;

    public CrawlBookPicPersistService(CrawlPicSaveProperties picSaveProperties, CrawlBookMapper bookMapper,
        NovelFileOssProperties ossProperties,
        @Qualifier("crawlBookPicPersistExecutor") ThreadPoolTaskExecutor crawlBookPicPersistExecutor,
        @Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.picSaveProperties = picSaveProperties;
        this.bookMapper = bookMapper;
        this.ossProperties = ossProperties;
        this.crawlBookPicPersistExecutor = crawlBookPicPersistExecutor;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 主库提交成功后异步执行，避免阻塞采集事务。
     */
    public void schedulePersist(Long bookId) {
        schedulePersist(bookId, null);
    }

    /**
     * 与 {@link #schedulePersist(Long)} 相同，但可指定远程封面 URL（当 {@code book.pic_url} 已为默认图、映射表也无快照时使用）。
     *
     * @param remoteCoverUrlOverride 非空且为 http(s) 时优先于 {@code crawl_xiaoshuo_novel_map.np_source_pic_url} 与 {@code book.pic_url}
     */
    public void schedulePersist(Long bookId, String remoteCoverUrlOverride) {
        if (bookId == null) {
            return;
        }
        final String override = StringUtils.trimToNull(remoteCoverUrlOverride);
        crawlBookPicPersistExecutor.execute(() -> {
            try {
                persistAfterCommit(bookId, override);
            } catch (Exception e) {
                log.error("crawl book pic persist failed bookId={}", bookId, e);
            }
        });
    }

    /**
     * 当前线程同步执行封面转存（用于热度入库等需严格顺序的阶段；不等同 {@link #schedulePersist} 的异步）。
     */
    public void persistCoverSynchronously(Long bookId) {
        persistCoverSynchronously(bookId, null);
    }

    /**
     * @param remoteCoverUrlOverride 可为 null，逻辑同 {@link #schedulePersist(Long, String)}
     */
    public void persistCoverSynchronously(Long bookId, String remoteCoverUrlOverride) {
        if (bookId == null) {
            return;
        }
        try {
            persistAfterCommit(bookId, StringUtils.trimToNull(remoteCoverUrlOverride));
        } catch (Exception e) {
            log.error("crawl book pic persist sync failed bookId={}", bookId, e);
        }
    }

    /**
     * 启动完成后：对映射表中封面未标记成功的书重新入队转存（下载失败或此前未跑过 persist 的书）。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void enqueueStartupRetryForMapCoversPending(ApplicationReadyEvent ignored) {
        if (!picSaveProperties.isStartupRetryMapCovers()) {
            return;
        }
        int max = Math.max(1, picSaveProperties.getStartupRetryMapCoversMax());
        try {
            List<Long> ids = jdbcTemplate.query(
                "SELECT np_book_id FROM crawl_xiaoshuo_novel_map "
                    + "WHERE (cover_downloaded IS NULL OR cover_downloaded <> 1) "
                    + "ORDER BY np_book_id ASC LIMIT ?",
                (rs, rowNum) -> rs.getLong(1),
                max);
            if (ids.isEmpty()) {
                log.debug("crawl pic persist startup retry: no pending rows in crawl_xiaoshuo_novel_map");
                return;
            }
            for (Long id : ids) {
                schedulePersist(id);
            }
            log.info("crawl pic persist startup retry: enqueued npBookIds count={} (cap={})", ids.size(), max);
        } catch (Exception e) {
            log.warn("crawl pic persist startup retry: query failed, skip: {}", e.getMessage());
        }
    }

    void persistAfterCommit(Long bookId) {
        persistAfterCommit(bookId, null);
    }

    void persistAfterCommit(Long bookId, String remoteCoverUrlOverride) {
        if (isCoverDownloadRecordedInMap(bookId)) {
            log.info("crawl pic persist skip: crawl_xiaoshuo_novel_map.cover_downloaded=1 bookId={}", bookId);
            return;
        }

        Optional<Book> bookOpt = bookMapper.selectByPrimaryKey(bookId);
        if (bookOpt.isEmpty()) {
            log.warn("crawl pic persist skip: book not found bookId={}", bookId);
            return;
        }
        Book loadedBook = bookOpt.get();
        // 入参覆盖（接口显式传入）→ 映射表快照 → book.pic_url
        String src = StringUtils.trimToNull(remoteCoverUrlOverride);
        if (!isRemoteHttpCoverUrl(src)) {
            src = StringUtils.trimToNull(queryNpSourcePicUrlFromMap(bookId));
        }
        if (!isRemoteHttpCoverUrl(src)) {
            src = StringUtils.trimToNull(loadedBook.getPicUrl());
        }
        if (!isRemoteHttpCoverUrl(src)) {
            log.warn(
                "crawl pic persist skip: no usable remote cover URL (coverUrl override, map np_source_pic_url, book.pic_url) bookId={}",
                bookId);
            return;
        }
        String picSavePath = normalizePicRoot(picSaveProperties.getPath());
        if (StringUtils.isBlank(picSavePath)) {
            log.warn("crawl pic persist skip: pic.save.path is blank bookId={}", bookId);
            return;
        }
        String storage = StringUtils.defaultString(picSaveProperties.getStorage(), "local");
        String newPic;
        if ("OSS".equals(storage)) {
            newPic = transToOss(src, picSavePath);
        } else {
            newPic = FileUtil.network2Local(src, picSavePath, Constants.LOCAL_PIC_PREFIX);
        }
        if (DEFAULT_COVER.equals(newPic)) {
            log.warn("crawl pic persist: trans returned default cover bookId={} src={}", bookId, src);
        } else {
            log.info("crawl pic persist ok bookId={} src={} newPic={}", bookId, src, newPic);
        }
        int rows = bookMapper.update(update(book)
            .set(picUrl).equalTo(newPic)
            .set(updateTime).equalTo(new Date())
            .where(id, isEqualTo(bookId))
            .build()
            .render(RenderingStrategies.MYBATIS3));
        log.info("crawl pic persist db updated bookId={} rows={}", bookId, rows);
        if (!DEFAULT_COVER.equals(newPic) && rows > 0) {
            markCoverDownloadedInMap(bookId, src);
        } else if (!DEFAULT_COVER.equals(newPic) && rows == 0) {
            log.warn("crawl pic persist: book row not updated, skip map cover_downloaded npBookId={}", bookId);
        }
    }

    private String queryNpSourcePicUrlFromMap(long npBookId) {
        try {
            List<String> rows = jdbcTemplate.query(
                "SELECT np_source_pic_url FROM crawl_xiaoshuo_novel_map WHERE np_book_id = ? LIMIT 1",
                (rs, rn) -> rs.getString(1),
                npBookId);
            if (rows.isEmpty()) {
                return null;
            }
            return StringUtils.trimToNull(rows.get(0));
        } catch (Exception e) {
            log.debug("crawl pic persist: np_source_pic_url query failed npBookId={}, column missing?: {}",
                npBookId, e.getMessage());
            return null;
        }
    }

    /** 映射表已标记则不再走网络下载（异步入口即判断）。 */
    private boolean isCoverDownloadRecordedInMap(long npBookId) {
        try {
            List<Integer> rows = jdbcTemplate.query(
                "SELECT cover_downloaded FROM crawl_xiaoshuo_novel_map WHERE np_book_id = ? LIMIT 1",
                (rs, rn) -> rs.getInt(1),
                npBookId);
            return !rows.isEmpty() && rows.get(0) == 1;
        } catch (Exception e) {
            log.debug("crawl pic persist: cover_downloaded query failed npBookId={}, proceed download: {}",
                npBookId, e.getMessage());
            return false;
        }
    }

    /**
     * 成功写入非默认封面后：更新 {@code cover_downloaded}，并在 {@code np_source_pic_url} 为空时写入本次下载使用的远程 URL；
     * 若无映射行则插入占位行（{@code xs_novel_id=0}），供后续老库同步覆盖为真实 id。
     */
    private void markCoverDownloadedInMap(long npBookId, String remoteDownloadSrc) {
        String snap = StringUtils.left(StringUtils.trimToEmpty(remoteDownloadSrc), 2048);
        try {
            int updated = jdbcTemplate.update(
                "UPDATE crawl_xiaoshuo_novel_map SET cover_downloaded = 1, "
                    + "np_source_pic_url = COALESCE(NULLIF(TRIM(np_source_pic_url), ''), ?) WHERE np_book_id = ?",
                snap, npBookId);
            if (updated == 0) {
                jdbcTemplate.update(
                    "INSERT INTO crawl_xiaoshuo_novel_map (np_book_id, xs_novel_id, cover_downloaded, xs_num_allvisit, "
                        + "xs_order_id, np_source_pic_url) VALUES (?, ?, 1, NULL, NULL, ?)",
                    npBookId, XS_NOVEL_ID_COVER_ONLY_PLACEHOLDER, snap.isEmpty() ? null : snap);
                log.info("crawl pic persist: inserted cover-only map row npBookId={}", npBookId);
            }
        } catch (Exception e) {
            log.warn("crawl pic persist: mark crawl_xiaoshuo_novel_map failed npBookId={}: {}", npBookId, e.getMessage());
        }
    }

    /**
     * 是否可作为「从采集源拉取」的封面 URL（http(s) 且非默认图、非已落库的本地前缀路径）。
     */
    public static boolean isRemoteHttpCoverUrl(String picUrl) {
        if (StringUtils.isBlank(picUrl)) {
            return false;
        }
        String u = picUrl.trim();
        if (DEFAULT_COVER.equals(u)) {
            return false;
        }
        if (!StringUtils.startsWithAny(u.toLowerCase(), "http://", "https://")) {
            return false;
        }
        return !u.contains(Constants.LOCAL_PIC_PREFIX);
    }

    private static String normalizePicRoot(String path) {
        if (StringUtils.isBlank(path)) {
            return "";
        }
        String p = path.trim();
        return p.endsWith("/") || p.endsWith("\\") ? p : p + "/";
    }

    /**
     * 与 {@link com.java2nb.novel.service.impl.OssFileServiceImpl#transFile} 同逻辑。
     */
    private String transToOss(String picSrc, String picSavePath) {
        log.info("crawl Oss transFile: start remote={}", picSrc);
        String filePath = FileUtil.network2Local(picSrc, picSavePath, Constants.LOCAL_PIC_PREFIX);
        log.info("crawl Oss transFile: after download tempPath={}", filePath);
        File file;
        if (filePath.contains(Constants.LOCAL_PIC_PREFIX)) {
            file = new File(picSavePath + filePath);
        } else {
            log.warn("crawl Oss transFile: skip upload (not local temp) path={}", filePath);
            return filePath;
        }
        String objectKey = filePath.replaceFirst("^/+", "");
        OSSClient ossClient = new OSSClient(ossProperties.getEndpoint(), ossProperties.getKeyId(),
            ossProperties.getKeySecret());
        try {
            if (StringUtils.isAnyBlank(ossProperties.getBucketName(), ossProperties.getWebUrl())) {
                log.error("crawl Oss transFile: novel.file bucket/web-url not configured");
                return DEFAULT_COVER;
            }
            if (!ossClient.doesBucketExist(ossProperties.getBucketName())) {
                ossClient.createBucket(ossProperties.getBucketName());
                CreateBucketRequest createBucketRequest = new CreateBucketRequest(ossProperties.getBucketName());
                createBucketRequest.setCannedACL(CannedAccessControlList.PublicRead);
                ossClient.createBucket(createBucketRequest);
            }
            log.info("crawl Oss transFile: putObject bucket={} key={}", ossProperties.getBucketName(), objectKey);
            PutObjectResult result = ossClient.putObject(
                new PutObjectRequest(ossProperties.getBucketName(), objectKey, file));
            ossClient.setBucketAcl(ossProperties.getBucketName(), CannedAccessControlList.PublicRead);
            if (result != null) {
                String webUrl = trimTrailingSlash(ossProperties.getWebUrl()) + "/" + objectKey;
                log.info("crawl Oss transFile ok webUrl={}", webUrl);
                return webUrl;
            }
            log.warn("crawl Oss transFile: putObject result null");
        } catch (Exception e) {
            log.error("crawl Oss transFile failed", e);
        } finally {
            ossClient.shutdown();
            if (file.exists() && !file.delete()) {
                log.warn("crawl Oss transFile: temp file delete failed {}", file.getAbsolutePath());
            }
        }
        return DEFAULT_COVER;
    }

    private static String trimTrailingSlash(String webUrl) {
        if (webUrl == null) {
            return "";
        }
        return webUrl.endsWith("/") ? webUrl.substring(0, webUrl.length() - 1) : webUrl;
    }
}
