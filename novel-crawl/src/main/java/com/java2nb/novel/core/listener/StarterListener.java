package com.java2nb.novel.core.listener;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.java2nb.novel.core.crawl.CrawlParser;
import com.java2nb.novel.core.crawl.RuleBean;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.BookIndex;
import com.java2nb.novel.entity.CrawlSingleTask;
import com.java2nb.novel.entity.CrawlSource;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.service.CrawlService;
import com.java2nb.novel.utils.Constants;
import jakarta.servlet.ServletContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.time.DateUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 应用启动后拉起后台线程：自动更新队列（按条件轮询需更新的书）、单本采集任务队列。
 * <p>日志文案为英文，便于检索；业务说明见中文注释。</p>
 *
 * @author Administrator
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class StarterListener implements ServletContextInitializer {

    private final BookService bookService;

    private final CrawlService crawlService;

    private final CrawlParser crawlParser;

    @Value("${crawl.update.thread}")
    private int updateThreadCount;

    @Override
    public void onStartup(ServletContext servletContext) {
        for (int i = 0; i < updateThreadCount; i++) {
            new Thread(() -> {
                log.info("crawl: auto-update worker started");
                while (true) {
                    try {
                        //1.查询最新目录更新时间在一个月之内的前100条需要更新的数据
                        Date currentDate = new Date();
                        Date startDate = DateUtils.addDays(currentDate, -30);
                        List<Book> bookList;
                        synchronized (this) {
                            bookList = bookService.queryNeedUpdateBook(startDate, 100);
                        }
                        if (!bookList.isEmpty()) {
                            log.info("crawl: auto-update batch size={}", bookList.size());
                        }
                        for (Book needUpdateBook : bookList) {
                            try {
                                log.info(
                                    "crawl: auto-update begin npBookId={} sourceBookId={} sourceId={} title={}",
                                    needUpdateBook.getId(), needUpdateBook.getCrawlBookId(),
                                    needUpdateBook.getCrawlSourceId(), needUpdateBook.getBookName());
                                //查询爬虫源规则
                                CrawlSource source = crawlService.queryCrawlSource(needUpdateBook.getCrawlSourceId());
                                RuleBean ruleBean = new ObjectMapper().readValue(source.getCrawlRule(), RuleBean.class);
                                //解析小说基本信息
                                crawlParser.parseBook(ruleBean, needUpdateBook.getCrawlBookId(), book -> {
                                    //这里只做老书更新
                                    book.setId(needUpdateBook.getId());
                                    book.setWordCount(needUpdateBook.getWordCount());
                                    if (needUpdateBook.getPicUrl() != null && needUpdateBook.getPicUrl()
                                        .contains(Constants.LOCAL_PIC_PREFIX)) {
                                        //本地图片则不更新
                                        book.setPicUrl(null);
                                    }
                                    //查询已存在的章节
                                    Map<Integer, BookIndex> existBookIndexMap = bookService.queryExistBookIndexMap(
                                        needUpdateBook.getId());
                                    //解析章节目录
                                    boolean completed = crawlParser.parseBookIndexAndContent(needUpdateBook.getCrawlBookId(), book,
                                        ruleBean, existBookIndexMap, chapter -> {
                                            bookService.updateBookAndIndexAndContent(book, chapter.getBookIndexList(),
                                                chapter.getBookContentList(), existBookIndexMap);
                                        });
                                    if (completed) {
                                        bookService.completeCrawlBook(book.getId());
                                    }
                                });
                                log.info("crawl: auto-update done npBookId={} sourceBookId={}", needUpdateBook.getId(),
                                    needUpdateBook.getCrawlBookId());
                            } catch (Exception e) {
                                log.error("crawl: auto-update failed npBookId={} err={}", needUpdateBook.getId(),
                                    e.getMessage(), e);
                            }

                        }
                        //  休眠10分钟
                        TimeUnit.MINUTES.sleep(10);
                    } catch (Exception e) {
                        log.error(e.getMessage(), e);
                    }

                }
            }).start();


        }

        new Thread(() -> {
            log.info("crawl: single-task worker started");
            while (true) {
                CrawlSingleTask task = null;
                byte crawlStatus = 0;
                try {
                    //获取采集任务
                    task = crawlService.getCrawlSingleTask();

                    if (task != null) {
                        log.info(
                            "crawl: single-task picked taskId={} sourceId={} catId={} sourceBookId={} bookName={}",
                            task.getId(), task.getSourceId(), task.getCatId(), task.getSourceBookId(),
                            task.getBookName());
                        //查询爬虫规则
                        CrawlSource source = crawlService.queryCrawlSource(task.getSourceId());
                        RuleBean ruleBean = new ObjectMapper().readValue(source.getCrawlRule(), RuleBean.class);

                        CrawlParser.enterSingleBookTaskCrawlContext();
                        try {
                            if (crawlService.parseBookAndSave(task.getCatId(), ruleBean, task.getSourceId(),
                                task.getSourceBookId())) {
                                //采集成功
                                crawlStatus = 1;
                                log.info("crawl: single-task success taskId={} sourceBookId={}", task.getId(),
                                    task.getSourceBookId());
                            } else {
                                log.warn("crawl: single-task failed taskId={} sourceBookId={}", task.getId(),
                                    task.getSourceBookId());
                            }
                        } finally {
                            CrawlParser.leaveSingleBookTaskCrawlContext();
                        }

                    }

                    //休眠1分钟
                    TimeUnit.MINUTES.sleep(1);

                } catch (Exception e) {
                    log.error("crawl: single-task loop error err={}", e.getMessage(), e);
                }
                if (task != null) {
                    crawlService.updateCrawlSingleTask(task, crawlStatus);
                    log.debug("crawl: single-task status saved taskId={} finalStatus={}", task.getId(), crawlStatus);
                }

            }
        }).start();
    }
}
