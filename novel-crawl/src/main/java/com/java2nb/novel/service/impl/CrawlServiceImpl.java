package com.java2nb.novel.service.impl;

import com.java2nb.novel.core.crawl.ChapterProgress;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.pagehelper.PageHelper;
import com.java2nb.novel.core.cache.CacheKey;
import com.java2nb.novel.core.cache.CacheService;
import com.java2nb.novel.core.crawl.CrawlParser;
import com.java2nb.novel.core.crawl.RuleBean;
import com.java2nb.novel.core.enums.ResponseStatus;
import com.java2nb.novel.core.utils.SpringUtil;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.CrawlSingleTask;
import com.java2nb.novel.entity.CrawlSource;
import com.java2nb.novel.mapper.CrawlSingleTaskDynamicSqlSupport;
import com.java2nb.novel.mapper.CrawlSingleTaskMapper;
import com.java2nb.novel.mapper.CrawlSourceDynamicSqlSupport;
import com.java2nb.novel.mapper.CrawlSourceMapper;
import com.java2nb.novel.entity.BookIndex;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.service.CrawlService;
import com.java2nb.novel.utils.Constants;
import com.java2nb.novel.utils.CrawlHttpClient;
import com.java2nb.novel.vo.CrawlSingleTaskVO;
import com.java2nb.novel.vo.CrawlSourceVO;
import io.github.xxyopen.model.page.PageBean;
import io.github.xxyopen.model.page.builder.pagehelper.PageBuilder;
import io.github.xxyopen.util.IdWorker;
import io.github.xxyopen.util.ThreadUtil;
import io.github.xxyopen.web.exception.BusinessException;
import io.github.xxyopen.web.util.BeanUtil;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.mybatis.dynamic.sql.render.RenderingStrategies;
import org.mybatis.dynamic.sql.select.render.SelectStatementProvider;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.java2nb.novel.mapper.CrawlSourceDynamicSqlSupport.*;
import static org.mybatis.dynamic.sql.SqlBuilder.isEqualTo;
import static org.mybatis.dynamic.sql.select.SelectDSL.select;

/**
 * 爬虫源管理、分类列表采集、单书入库编排。
 * <p>进度日志前缀 {@code crawl:}，文案为英文。</p>
 *
 * @author Administrator
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CrawlServiceImpl implements CrawlService {

    private final CrawlParser crawlParser;

    private final CrawlSourceMapper crawlSourceMapper;

    private final CrawlSingleTaskMapper crawlSingleTaskMapper;

    private final BookService bookService;

    private final CacheService cacheService;

    private final IdWorker idWorker = IdWorker.INSTANCE;

    private final CrawlHttpClient crawlHttpClient;



    @Override
    public void addCrawlSource(CrawlSource source) {
        Date currentDate = new Date();
        source.setCreateTime(currentDate);
        source.setUpdateTime(currentDate);
        crawlSourceMapper.insertSelective(source);

    }

    @Override
    public void updateCrawlSource(CrawlSource source) {
        if (source.getId() != null) {
            Optional<CrawlSource> opt = crawlSourceMapper.selectByPrimaryKey(source.getId());
            if (opt.isPresent()) {
                CrawlSource crawlSource = opt.get();
                if (crawlSource.getSourceStatus() == (byte) 1) {
                    //关闭
                    openOrCloseCrawl(crawlSource.getId(), (byte) 0);
                }
                Date currentDate = new Date();
                crawlSource.setUpdateTime(currentDate);
                crawlSource.setCrawlRule(source.getCrawlRule());
                crawlSource.setSourceName(source.getSourceName());
                crawlSourceMapper.updateByPrimaryKey(crawlSource);
            }
        }
    }

    @Override
    public PageBean<CrawlSource> listCrawlByPage(int page, int pageSize) {
        PageHelper.startPage(page, pageSize);
        SelectStatementProvider render = select(id, sourceName, sourceStatus, createTime, updateTime)
            .from(crawlSource)
            .orderBy(updateTime)
            .build()
            .render(RenderingStrategies.MYBATIS3);
        List<CrawlSource> crawlSources = crawlSourceMapper.selectMany(render);
        PageBean<CrawlSource> pageBean = PageBuilder.build(crawlSources);
        pageBean.setList(BeanUtil.copyList(crawlSources, CrawlSourceVO.class));
        return pageBean;
    }

    @SneakyThrows
    @Override
    public void openOrCloseCrawl(Integer sourceId, Byte sourceStatus) {

        //判断是开启还是关闭，如果是关闭，则修改数据库状态后获取该爬虫正在运行的线程集合并全部停止
        //如果是开启，先查询数据库中状态，判断该爬虫源是否还在运行，如果在运行，则忽略，
        // 如果没有则修改数据库状态，并启动线程爬取小说数据加入到runningCrawlThread中
        if (sourceStatus == (byte) 0) {
            //关闭,直接修改数据库状态，并直接修改数据库状态后获取该爬虫正在运行的线程集合全部停止
            SpringUtil.getBean(CrawlService.class).updateCrawlSourceStatus(sourceId, sourceStatus);
            Set<Long> runningCrawlThreadId = (Set<Long>) cacheService.getObject(
                CacheKey.RUNNING_CRAWL_THREAD_KEY_PREFIX + sourceId);
            if (runningCrawlThreadId != null) {
                for (Long ThreadId : runningCrawlThreadId) {
                    Thread thread = ThreadUtil.findThread(ThreadId);
                    if (thread != null && thread.isAlive()) {
                        thread.interrupt();
                    }
                }
            }
            log.info("crawl: source stopped sourceId={} interruptedThreads={}", sourceId,
                runningCrawlThreadId == null ? 0 : runningCrawlThreadId.size());

        } else {
            //开启
            //查询爬虫源状态和规则
            CrawlSource source = queryCrawlSource(sourceId);
            Byte realSourceStatus = source.getSourceStatus();

            if (realSourceStatus == (byte) 0) {
                //该爬虫源已经停止运行了,修改数据库状态，并启动线程爬取小说数据加入到runningCrawlThread中
                SpringUtil.getBean(CrawlService.class).updateCrawlSourceStatus(sourceId, sourceStatus);
                RuleBean ruleBean = new ObjectMapper().readValue(source.getCrawlRule(), RuleBean.class);

                Set<Long> threadIds = new HashSet<>();
                //按分类开始爬虫解析任务
                for (int i = 1; i < 8; i++) {
                    final int catId = i;
                    Thread thread = new Thread(() -> CrawlServiceImpl.this.parseBookList(catId, ruleBean, sourceId));
                    thread.start();
                    //thread加入到监控缓存中
                    threadIds.add(thread.getId());

                }
                cacheService.setObject(CacheKey.RUNNING_CRAWL_THREAD_KEY_PREFIX + sourceId, threadIds);
                log.info("crawl: source started sourceId={} categoryThreads={}", sourceId, threadIds.size());

            } else {
                log.info("crawl: source start ignored, already running sourceId={} dbStatus={}", sourceId,
                    realSourceStatus);
            }


        }

    }

    @Override
    public CrawlSource queryCrawlSource(Integer sourceId) {
        SelectStatementProvider render = select(CrawlSourceDynamicSqlSupport.sourceStatus,
            CrawlSourceDynamicSqlSupport.crawlRule)
            .from(crawlSource)
            .where(id, isEqualTo(sourceId))
            .build()
            .render(RenderingStrategies.MYBATIS3);
        return crawlSourceMapper.selectMany(render).get(0);
    }

    @Override
    public void addCrawlSingleTask(CrawlSingleTask singleTask) {

        if (bookService.queryIsExistByBookNameAndAuthorName(singleTask.getBookName(), singleTask.getAuthorName())) {
            throw new BusinessException(ResponseStatus.BOOK_EXISTS);

        }
        singleTask.setCreateTime(new Date());
        crawlSingleTaskMapper.insertSelective(singleTask);


    }

    @Override
    public PageBean<CrawlSingleTask> listCrawlSingleTaskByPage(int page, int pageSize) {
        PageHelper.startPage(page, pageSize);
        SelectStatementProvider render = select(CrawlSingleTaskDynamicSqlSupport.crawlSingleTask.allColumns())
            .from(CrawlSingleTaskDynamicSqlSupport.crawlSingleTask)
            .orderBy(CrawlSingleTaskDynamicSqlSupport.createTime.descending())
            .build()
            .render(RenderingStrategies.MYBATIS3);
        List<CrawlSingleTask> crawlSingleTasks = crawlSingleTaskMapper.selectMany(render);
        PageBean<CrawlSingleTask> pageBean = PageBuilder.build(crawlSingleTasks);
        pageBean.setList(BeanUtil.copyList(crawlSingleTasks, CrawlSingleTaskVO.class));
        return pageBean;
    }

    @Override
    public void delCrawlSingleTask(Long id) {
        crawlSingleTaskMapper.deleteByPrimaryKey(id);
    }

    @Override
    public CrawlSingleTask getCrawlSingleTask() {

        List<CrawlSingleTask> list = crawlSingleTaskMapper.selectMany(
            select(CrawlSingleTaskDynamicSqlSupport.crawlSingleTask.allColumns())
                .from(CrawlSingleTaskDynamicSqlSupport.crawlSingleTask)
                .where(CrawlSingleTaskDynamicSqlSupport.taskStatus, isEqualTo((byte) 2))
                .orderBy(CrawlSingleTaskDynamicSqlSupport.createTime)
                .limit(1)
                .build()
                .render(RenderingStrategies.MYBATIS3));

        return list.size() > 0 ? list.get(0) : null;
    }

    @Override
    public void updateCrawlSingleTask(CrawlSingleTask task, Byte status) {
        byte excCount = task.getExcCount();
        excCount += 1;
        task.setExcCount(excCount);
        if (status == 1 || excCount == 5) {
            //当采集成功或者采集次数等于5，则更新采集最终状态，并停止采集
            task.setTaskStatus(status);
        }
        crawlSingleTaskMapper.updateByPrimaryKeySelective(task);

    }

    @Override
    public CrawlSource getCrawlSource(Integer id) {
        Optional<CrawlSource> opt = crawlSourceMapper.selectByPrimaryKey(id);
        if (opt.isPresent()) {
            CrawlSource crawlSource = opt.get();
            return crawlSource;
        }
        return null;
    }

    /**
     * 解析分类列表
     */
    @Override
    public void parseBookList(int catId, RuleBean ruleBean, Integer sourceId) {
        // 按分类分页拉列表并逐本 parseBookAndSave
        log.info("crawl: category list thread started sourceId={} catId={} threadId={}", sourceId, catId,
            Thread.currentThread().threadId());

        //当前页码1
        int page = 1;
        int totalPage = page;

        while (page <= totalPage) {

            try {
                String catIdRule = ruleBean.getCatIdRule().get("catId" + catId);
                if (StringUtils.isNotBlank(catIdRule)) {
                    String catBookListUrl = "";
                    if (StringUtils.isNotBlank(ruleBean.getBookListUrl())) {
                        // 兼容老规则
                        // 拼接分类URL
                        catBookListUrl = ruleBean.getBookListUrl()
                            .replace("{catId}", catIdRule)
                            .replace("{page}", page + "");
                    } else {
                        // 新规则
                        // 拼接分类URL
                        catBookListUrl = catIdRule.replace("{page}", page + "");
                    }
                    log.info("crawl: category list page sourceId={} catId={} page={}/{} url={}", sourceId, catId, page,
                        totalPage, catBookListUrl);

                    String bookListHtml = crawlHttpClient.get(catBookListUrl, ruleBean.getCharset());
                    if (bookListHtml == null) {
                        log.warn("crawl: category list HTML empty sourceId={} catId={} page={} url={}", sourceId, catId,
                            page, catBookListUrl);
                    }
                    if (bookListHtml != null) {
                        Pattern bookIdPatten = Pattern.compile(ruleBean.getBookIdPatten());
                        Matcher bookIdMatcher = bookIdPatten.matcher(bookListHtml);
                        boolean isFindBookId = bookIdMatcher.find();
                        while (isFindBookId) {
                            try {
                                //1.阻塞过程（使用了 sleep,同步锁的 wait,socket 中的 receiver,accept 等方法时）
                                //捕获中断异常InterruptedException来退出线程。
                                //2.非阻塞过程中通过判断中断标志来退出线程。
                                if (Thread.currentThread().isInterrupted()) {
                                    return;
                                }

                                String bookId = bookIdMatcher.group(1);
                                log.debug("crawl: list matched sourceBookId={} sourceId={} catId={}", bookId, sourceId,
                                    catId);
                                parseBookAndSave(catId, ruleBean, sourceId, bookId);
                            } catch (Exception e) {
                                log.error("crawl: single book parse failed sourceId={} catId={} page={} err={}",
                                    sourceId, catId, page, e.getMessage(), e);
                            }

                            isFindBookId = bookIdMatcher.find();
                        }

                        Pattern totalPagePatten = Pattern.compile(ruleBean.getTotalPagePatten());
                        Matcher totalPageMatcher = totalPagePatten.matcher(bookListHtml);
                        boolean isFindTotalPage = totalPageMatcher.find();
                        if (isFindTotalPage) {

                            totalPage = Integer.parseInt(totalPageMatcher.group(1));
                            log.info("crawl: category list totalPage sourceId={} catId={} totalPage={}", sourceId, catId,
                                totalPage);

                        }


                    }
                } else {
                    log.debug("crawl: catIdRule missing for catId={}, skip category", catId);
                }
            } catch (Exception e) {
                log.error("crawl: category list loop error sourceId={} catId={} page={} err={}", sourceId, catId, page,
                    e.getMessage(), e);
            }
            if (page == totalPage) {
                // 第一遍采集完成，翻到第一页，继续第二次采集，适用于分页数比较少的最近更新列表
                log.info("crawl: category list round done, reset to page 1 sourceId={} catId={} totalPage={}", sourceId,
                    catId, totalPage);
                page = 0;
            }

            page += 1;
        }

        log.info("crawl: category list thread finished sourceId={} catId={}", sourceId, catId);
    }

    @Override
    public boolean parseBookAndSave(int catId, RuleBean ruleBean, Integer sourceId, String bookId) {
        return parseBookAndSave(catId, ruleBean, sourceId, bookId, false);
    }

    @Override
    public boolean parseBookAndSave(int catId, RuleBean ruleBean, Integer sourceId, String bookId,
        boolean deferPostProcessing) {
        return parseBookAndSave(catId, ruleBean, sourceId, bookId, deferPostProcessing, new ChapterProgress());
    }

    @Override
    public boolean parseBookAndSave(int catId, RuleBean ruleBean, Integer sourceId, String bookId,
        boolean deferPostProcessing, ChapterProgress progress) {
        log.info("crawl: begin book ingest sourceId={} catId={} sourceBookId={}", sourceId, catId, bookId);

        final AtomicBoolean parseResult = new AtomicBoolean(false);
        final AtomicReference<Long> completedBookId = new AtomicReference<>();

        crawlParser.parseBook(ruleBean, bookId, book -> {
            if (book.getBookName() == null || book.getAuthorName() == null) {
                log.warn("crawl: skip ingest, title or author empty sourceBookId={} bookName={} author={}", bookId,
                    book.getBookName(), book.getAuthorName());
                return;
            }
            Book existBook = bookService.queryBookByBookNameAndAuthorName(book.getBookName(), book.getAuthorName());
            if (existBook != null) {
                completedBookId.set(existBook.getId());
                ingestChaptersForExistingBook(existBook, book, bookId, ruleBean, sourceId, parseResult, progress);
                return;
            }
            // 新书：落章前再查一次，避免并发下已入库却仍走「全新开采」
            Book raced = bookService.queryBookByBookNameAndAuthorName(book.getBookName(), book.getAuthorName());
            if (raced != null) {
                completedBookId.set(raced.getId());
                log.info("crawl: new ingest path switched to existing npBookId={} sourceBookId={} title={}",
                    raced.getId(), bookId, book.getBookName());
                ingestChaptersForExistingBook(raced, book, bookId, ruleBean, sourceId, parseResult, progress);
                return;
            }
            book.setCatId(catId);
            book.setCatName(bookService.queryCatNameByCatId(catId));
            if (catId == 7) {
                book.setWorkDirection((byte) 1);
            } else {
                book.setWorkDirection((byte) 0);
            }
            book.setCrawlBookId(bookId);
            book.setCrawlSourceId(sourceId);
            book.setCrawlLastTime(new Date());
            book.setId(idWorker.nextId());
            completedBookId.set(book.getId());
            boolean parseIndexContentResult = crawlParser.parseBookIndexAndContent(bookId, book, ruleBean,
                new HashMap<>(0), progress, chapter -> {
                    bookService.saveBookAndIndexAndContent(book, chapter.getBookIndexList(),
                        chapter.getBookContentList());
                });
            parseResult.set(parseIndexContentResult);
            log.info("crawl: new book ingest finished npBookId={} sourceBookId={} title={} chapterParseOk={}",
                book.getId(), bookId, book.getBookName(), parseIndexContentResult);
        });

        if (parseResult.get() && !deferPostProcessing && completedBookId.get() != null) {
            bookService.completeCrawlBook(completedBookId.get());
        }
        return parseResult.get();

    }

    /**
     * 已存在书名+作者：先写爬虫元数据，再按配置做增量/全量章节目录与正文；与源站 bookId 变更后也续采。
     */
    private void ingestChaptersForExistingBook(Book existBookRow, Book parsedFromSource, String sourceBookId,
        RuleBean ruleBean, Integer sourceId, AtomicBoolean parseResult, ChapterProgress progress) {
        bookService.updateCrawlProperties(existBookRow.getId(), sourceId, sourceBookId);
        Book fresh = bookService.queryBookById(existBookRow.getId());
        if (fresh == null) {
            log.warn("crawl: exist book missing after crawl meta update npBookId={}", existBookRow.getId());
            parseResult.set(false);
            return;
        }
        Map<Integer, BookIndex> existBookIndexMap = bookService.queryExistBookIndexMap(fresh.getId());
        parsedFromSource.setId(fresh.getId());
        parsedFromSource.setWordCount(fresh.getWordCount());
        if (fresh.getPicUrl() != null && fresh.getPicUrl().contains(Constants.LOCAL_PIC_PREFIX)) {
            parsedFromSource.setPicUrl(null);
        }
        // Parser 根据 incremental-chapter-persist 决定逐章或整批提交，两种模式均实际更新旧书。
        boolean chapterOk = crawlParser.parseBookIndexAndContent(sourceBookId, parsedFromSource, ruleBean,
            existBookIndexMap, progress,
            chapter -> bookService.updateBookAndIndexAndContent(parsedFromSource, chapter.getBookIndexList(),
                chapter.getBookContentList(), existBookIndexMap));
        parseResult.set(chapterOk);
        log.info("crawl: exist book chapter ingest npBookId={} sourceBookId={} title={} chapterParseOk={}",
            fresh.getId(), sourceBookId, parsedFromSource.getBookName(), chapterOk);
    }

    @Override
    public void updateCrawlSourceStatus(Integer sourceId, Byte sourceStatus) {
        CrawlSource source = new CrawlSource();
        source.setId(sourceId);
        source.setSourceStatus(sourceStatus);
        crawlSourceMapper.updateByPrimaryKeySelective(source);
    }

    @Override
    public List<CrawlSource> queryCrawlSourceByStatus(Byte sourceStatus) {
        SelectStatementProvider render = select(CrawlSourceDynamicSqlSupport.id,
            CrawlSourceDynamicSqlSupport.sourceStatus, CrawlSourceDynamicSqlSupport.crawlRule)
            .from(crawlSource)
            .where(CrawlSourceDynamicSqlSupport.sourceStatus, isEqualTo(sourceStatus))
            .build()
            .render(RenderingStrategies.MYBATIS3);
        return crawlSourceMapper.selectMany(render);
    }
}
