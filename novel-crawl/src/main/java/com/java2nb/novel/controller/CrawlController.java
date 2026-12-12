package com.java2nb.novel.controller;

import com.java2nb.novel.core.cache.CacheKey;
import com.java2nb.novel.core.cache.CacheService;
import com.java2nb.novel.core.utils.HttpUtil;
import io.github.xxyopen.model.page.PageBean;

import com.java2nb.novel.entity.CrawlSingleTask;
import com.java2nb.novel.entity.CrawlSource;
import com.java2nb.novel.crawlpic.CrawlBookPicPersistService;
import com.java2nb.novel.service.CrawlService;
import com.java2nb.novel.xiaoshuo.XiaoshuoLegacySyncService;
import com.java2nb.novel.xiaoshuo.XiaoshuodbHotIngestService;
import com.java2nb.novel.xiaoshuo.XiaoshuodbSyncProperties;
import io.github.xxyopen.model.resp.RestResult;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author Administrator
 */
@RestController
@RequestMapping("crawl")
@RequiredArgsConstructor
public class CrawlController {

    private final CrawlService crawlService;

    private final CacheService cacheService;

    private final ObjectProvider<XiaoshuodbHotIngestService> hotIngestService;

    private final ObjectProvider<XiaoshuoLegacySyncService> xiaoshuoLegacySyncService;

    private final ObjectProvider<CrawlBookPicPersistService> crawlBookPicPersistService;

    private final XiaoshuodbSyncProperties xiaoshuodbSyncProperties;
    /**
     * 新增爬虫源
     * */
    @PostMapping("addCrawlSource")
    public RestResult<Void> addCrawlSource(CrawlSource source){
        crawlService.addCrawlSource(source);

        return RestResult.ok();

    }

    /**
     * 爬虫源分页列表查询
     * */
    @GetMapping("listCrawlByPage")
    public RestResult<PageBean<CrawlSource>> listCrawlByPage(@RequestParam(value = "curr", defaultValue = "1") int page, @RequestParam(value = "limit", defaultValue = "10") int pageSize){

        return RestResult.ok(crawlService.listCrawlByPage(page,pageSize));
    }
    /**
     * 获取爬虫源
     * */
    @GetMapping("getCrawlSource/{id}")
    public RestResult<CrawlSource> getCrawlSource(@PathVariable("id") Integer id){
        CrawlSource crawlSource=  crawlService.getCrawlSource(id);
        return RestResult.ok(crawlSource);

    }

    /**
     * 测试规则
     * @param rule
     * @param url
     * @param isRefresh
     * @return
     */
    @PostMapping("testParse")
    public RestResult<Object> testParse(String rule,String url,String isRefresh){

        Map<String,Object> resultMap=new HashMap<>();
        String html =null;
        if(url.startsWith("https://")||url.startsWith("http://")){
            String refreshCache="1";
            if(!refreshCache.equals(isRefresh)) {
                Object cache = cacheService.getObject(CacheKey.BOOK_TEST_PARSE + url);
                if (cache == null) {
                    isRefresh="1";
                }else {
                    html = (String) cache;
                }
            }
            if(refreshCache.equals(isRefresh)){
                html = HttpUtil.getByHttpClientWithChrome(url);
                if (html != null) {
                    cacheService.setObject(CacheKey.BOOK_TEST_PARSE + url, html, 60 * 10);
                }else{
                    resultMap.put("msg","html is null");
                    return RestResult.ok(resultMap);
                }
            }
        }else{
            resultMap.put("html","url is null");
            return RestResult.ok(resultMap);
        }
        Pattern pattern = Pattern.compile(rule);
        Matcher matcher = pattern.matcher(html);
        boolean isFind = matcher.find();
        resultMap.put("是否匹配",isFind);
        if(isFind){
            resultMap.put("匹配结果",matcher.group(1));
        }
       // resultMap.put("url",url);
        return RestResult.ok(resultMap);
    }
    /**
     * 修改爬虫源
     * */
    @PostMapping("updateCrawlSource")
    public RestResult<Void> updateCrawlSource(CrawlSource source) {
        crawlService.updateCrawlSource(source);
        return RestResult.ok();

    }
    /**
     * 开启或停止爬虫
     * */
    @PostMapping("openOrCloseCrawl")
    public RestResult<Void> openOrCloseCrawl(Integer sourceId,Byte sourceStatus){

        crawlService.openOrCloseCrawl(sourceId,sourceStatus);

        return RestResult.ok();
    }

    /**
     * 新增单本采集任务
     * */
    @PostMapping("addCrawlSingleTask")
    public RestResult<Void> addCrawlSingleTask(CrawlSingleTask singleTask){
        crawlService.addCrawlSingleTask(singleTask);

        return RestResult.ok();

    }

    /**
     * 单本采集任务分页列表查询
     * */
    @GetMapping("listCrawlSingleTaskByPage")
    public RestResult<PageBean<CrawlSingleTask>> listCrawlSingleTaskByPage(@RequestParam(value = "curr", defaultValue = "1") int page, @RequestParam(value = "limit", defaultValue = "10") int pageSize){

        return RestResult.ok(crawlService.listCrawlSingleTaskByPage(page,pageSize));
    }

    /**
     * 删除采集任务
     * */
    @DeleteMapping("delCrawlSingleTask/{id}")
    public RestResult<Void> delCrawlSingleTask(@PathVariable("id") Long id){

        crawlService.delCrawlSingleTask(id);

        return RestResult.ok();
    }

    /**
     * 从 xiaoshuodb 按访问量拉榜，在爬虫源 POST 搜索（书名完全一致才入库）；异步执行，须 {@code xiaoshuodb.sync.enabled=true}，
     * 且爬虫规则 JSON 中配置 {@code searchPostUrl}、{@code searchPostFormTemplate}、{@code searchResultEntryPatten}。
     */
    @PostMapping("scheduleHotIngestFromLegacy")
    public RestResult<Map<String, Object>> scheduleHotIngestFromLegacy(@RequestParam Integer sourceId,
        @RequestParam(required = false) Integer limit,
        @RequestParam(required = false) Integer catId,
        @RequestParam(required = false, defaultValue = "false") boolean restart) {
        if (!xiaoshuodbSyncProperties.isEnabled()) {
            throw new IllegalStateException("请先开启 xiaoshuodb.sync.enabled 并配置老库数据源");
        }
        XiaoshuodbHotIngestService svc = hotIngestService.getIfAvailable();
        if (svc == null) {
            throw new IllegalStateException("热度入库服务未加载（检查 xiaoshuodb.sync.enabled）");
        }
        boolean started = svc.scheduleHotIngest(sourceId, limit, catId, restart);
        Map<String, Object> body = new HashMap<>(4);
        body.put("started", started);
        body.put("restart", restart);
        if (!started) {
            body.put("msg", "已有热度入库任务正在执行，请等待结束或点击「停止热度」");
        }
        return RestResult.ok(body);
    }

    /**
     * 请求停止正在执行的热度入库（当前书仍会跑完）。
     */
    @PostMapping("stopHotIngestFromLegacy")
    public RestResult<Void> stopHotIngestFromLegacy() {
        XiaoshuodbHotIngestService svc = hotIngestService.getIfAvailable();
        if (svc != null) {
            svc.requestStopHotIngest();
        }
        return RestResult.ok();
    }

    /**
     * 热度入库是否运行中、是否已请求停止、当前执行的爬虫源 ID（无任务时为 null）。
     */
    @GetMapping("hotIngestStatus")
    public RestResult<Map<String, Object>> hotIngestStatus() {
        Map<String, Object> m = new HashMap<>(4);
        m.put("running", false);
        m.put("stopRequested", false);
        m.put("activeSourceId", null);
        XiaoshuodbHotIngestService svc = hotIngestService.getIfAvailable();
        if (svc != null) {
            m.put("running", svc.isHotIngestRunning());
            m.put("stopRequested", svc.isStopRequested());
            m.put("activeSourceId", svc.getActiveHotIngestSourceId());
            m.putAll(svc.hotIngestCheckpointSnapshot());
        }
        return RestResult.ok(m);
    }

    /**
     * 将已采集的 novel_plus 书籍异步同步到 xiaoshuodb（与写库后触发的逻辑相同）。
     * <p>须 {@code xiaoshuodb.sync.enabled=true}；至少传一种 ID 参数。</p>
     * <ul>
     *   <li>{@code npBookId}：单本主键 {@code book.id}</li>
     *   <li>{@code npBookIds}：多本，可重复传参，如 {@code npBookIds=1&npBookIds=2}</li>
     *   <li>{@code npBookIdsCsv}：逗号分隔，如 {@code 1,2,3}</li>
     * </ul>
     */
    @PostMapping("scheduleXiaoshuoLegacySync")
    public RestResult<Map<String, Object>> scheduleXiaoshuoLegacySync(@RequestParam(required = false) Long npBookId,
        @RequestParam(required = false) List<Long> npBookIds,
        @RequestParam(required = false) String npBookIdsCsv) {
        if (!xiaoshuodbSyncProperties.isEnabled()) {
            throw new IllegalStateException("请先开启 xiaoshuodb.sync.enabled 并配置老库数据源");
        }
        XiaoshuoLegacySyncService svc = xiaoshuoLegacySyncService.getIfAvailable();
        if (svc == null) {
            throw new IllegalStateException("老库同步服务未加载（检查 xiaoshuodb.sync.enabled）");
        }
        List<Long> ids = mergeNpBookIds(npBookId, npBookIds, npBookIdsCsv);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("请传 npBookId、npBookIds 或 npBookIdsCsv（均为 novel_plus.book.id）");
        }
        for (Long id : ids) {
            svc.scheduleSync(id);
        }
        Map<String, Object> body = new HashMap<>(4);
        body.put("scheduled", ids.size());
        body.put("npBookIds", ids);
        body.put("msg", "已排队异步同步，请查看日志 legacy: xiaoshuodb sync");
        return RestResult.ok(body);
    }

    /**
     * 将封面转存任务入队（与采集写库后 {@code scheduleCrawlBookPicPersistAfterCommit} 相同）。
     * <p>仅当 {@code pic.save.type=2} 时服务存在；否则接口不可用。</p>
     * <p>书 id 参数与 {@link #scheduleXiaoshuoLegacySync} 相同（{@code novel_plus.book.id}）。</p>
     * <p>可选 {@code coverUrl}：远程 http(s) 封面地址；当 {@code book.pic_url} 已是默认图且映射表无可用快照时传入。
     * 传 {@code coverUrl} 时<strong>一次只能排队一本书</strong>（仅允许解析出一个 id）。</p>
     */
    @PostMapping("scheduleBookCoverPersist")
    public RestResult<Map<String, Object>> scheduleBookCoverPersist(@RequestParam(required = false) Long npBookId,
        @RequestParam(required = false) List<Long> npBookIds,
        @RequestParam(required = false) String npBookIdsCsv,
        @RequestParam(required = false) String coverUrl) {
        CrawlBookPicPersistService svc = crawlBookPicPersistService.getIfAvailable();
        if (svc == null) {
            throw new IllegalStateException("封面异步转存未开启（请将 pic.save.type 设为 2 并重启）");
        }
        List<Long> ids = mergeNpBookIds(npBookId, npBookIds, npBookIdsCsv);
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("请传 npBookId、npBookIds 或 npBookIdsCsv（均为 novel_plus.book.id）");
        }
        String cover = StringUtils.trimToNull(coverUrl);
        if (cover != null && ids.size() != 1) {
            throw new IllegalArgumentException("传 coverUrl 时一次只能排队一本书（只传一个 book id）");
        }
        if (ids.size() == 1 && cover != null) {
            svc.schedulePersist(ids.get(0), cover);
        } else {
            for (Long id : ids) {
                svc.schedulePersist(id);
            }
        }
        Map<String, Object> body = new HashMap<>(4);
        body.put("scheduled", ids.size());
        body.put("npBookIds", ids);
        if (cover != null) {
            body.put("coverUrl", cover);
        }
        body.put("msg", "已排队异步封面转存，请查看日志 crawl book pic persist");
        return RestResult.ok(body);
    }

    private static List<Long> mergeNpBookIds(Long npBookId, List<Long> npBookIds, String npBookIdsCsv) {
        LinkedHashSet<Long> out = new LinkedHashSet<>();
        if (npBookId != null && npBookId > 0) {
            out.add(npBookId);
        }
        if (npBookIds != null) {
            for (Long id : npBookIds) {
                if (id != null && id > 0) {
                    out.add(id);
                }
            }
        }
        if (StringUtils.isNotBlank(npBookIdsCsv)) {
            for (String part : npBookIdsCsv.split(",")) {
                String t = StringUtils.trimToEmpty(part);
                if (t.isEmpty()) {
                    continue;
                }
                try {
                    long v = Long.parseLong(t);
                    if (v > 0) {
                        out.add(v);
                    }
                } catch (NumberFormatException ignored) {
                    // skip invalid token
                }
            }
        }
        return new ArrayList<>(out);
    }

}
