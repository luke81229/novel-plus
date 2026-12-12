package com.java2nb.novel.core.crawl;

import com.java2nb.novel.core.utils.RandomBookInfoUtil;
import com.java2nb.novel.core.utils.StringUtil;
import com.java2nb.novel.entity.Book;
import com.java2nb.novel.entity.BookContent;
import com.java2nb.novel.entity.BookIndex;
import com.java2nb.novel.service.BookService;
import com.java2nb.novel.utils.Constants;
import com.java2nb.novel.utils.CrawlHttpClient;
import io.github.xxyopen.util.IdWorker;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 爬虫解析器：请求详情页、目录页、正文页并组装 {@link Book} / 章节列表。
 * <p>日志为英文前缀 {@code crawl:}，便于过滤；业务含义见方法内中文注释。</p>
 *
 * @author Administrator
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CrawlParser {

    static final String PLACEHOLDER = "本章节正在手打中，请稍后再来阅读。";

    /**
     * 为 true 时表示当前线程处于「单本任务队列」采集（{@link com.java2nb.novel.core.listener.StarterListener} 单本 worker），
     * 不在章节之间插入 {@link #maybeHumanGapAfterChapterBodyRequest()} 休眠。
     */
    private static final ThreadLocal<Boolean> SINGLE_BOOK_TASK_CRAWL = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public static void enterSingleBookTaskCrawlContext() {
        SINGLE_BOOK_TASK_CRAWL.set(Boolean.TRUE);
    }

    public static void leaveSingleBookTaskCrawlContext() {
        SINGLE_BOOK_TASK_CRAWL.remove();
    }

    private final IdWorker ID_WORKER = IdWorker.INSTANCE;

    private final CrawlHttpClient crawlHttpClient;

    private final BookService bookService;

    @Value("${crawl.incremental-chapter-persist:true}")
    private boolean incrementalChapterPersist;

    @Value("${crawl.chapter-human-gap.enabled:true}")
    private boolean chapterHumanGapEnabled;

    @Value("${crawl.chapter-human-gap.min-ms:5000}")
    private int chapterHumanGapMinMs;

    @Value("${crawl.chapter-human-gap.max-ms:22000}")
    private int chapterHumanGapMaxMs;

    /**
     * 拉取书籍详情 HTML，解析书名、作者、封面等后交给 handler。
     */
    @SneakyThrows
    public void parseBook(RuleBean ruleBean, String bookId, CrawlBookHandler handler) {
        Book book = new Book();
        String bookDetailUrl = ruleBean.getBookDetailUrl().replace("{bookId}", bookId);
        log.info("crawl: fetch book detail sourceBookId={} url={}", bookId, bookDetailUrl);
        log.debug("crawl: book detail request charset={}", ruleBean.getCharset());
        String bookDetailHtml = crawlHttpClient.get(bookDetailUrl, ruleBean.getCharset());
        if (bookDetailHtml == null) {
            log.warn("crawl: book detail HTML empty sourceBookId={} url={}", bookId, bookDetailUrl);
        }
        if (bookDetailHtml != null) {
            Pattern bookNamePatten = PatternFactory.getPattern(ruleBean.getBookNamePatten());
            Matcher bookNameMatch = bookNamePatten.matcher(bookDetailHtml);
            boolean isFindBookName = bookNameMatch.find();
            if (isFindBookName) {
                String bookName = bookNameMatch.group(1);
                //设置小说名
                book.setBookName(bookName);
                Pattern authorNamePatten = PatternFactory.getPattern(ruleBean.getAuthorNamePatten());
                Matcher authorNameMatch = authorNamePatten.matcher(bookDetailHtml);
                boolean isFindAuthorName = authorNameMatch.find();
                if (isFindAuthorName) {
                    String authorName = authorNameMatch.group(1);
                    //设置作者名
                    book.setAuthorName(authorName);
                    if (StringUtils.isNotBlank(ruleBean.getPicUrlPatten())) {
                        Pattern picUrlPatten = PatternFactory.getPattern(ruleBean.getPicUrlPatten());
                        Matcher picUrlMatch = picUrlPatten.matcher(bookDetailHtml);
                        boolean isFindPicUrl = picUrlMatch.find();
                        if (isFindPicUrl) {
                            String picUrl = picUrlMatch.group(1);
                            if (StringUtils.isNotBlank(picUrl) && StringUtils.isNotBlank(ruleBean.getPicUrlPrefix())) {
                                picUrl = ruleBean.getPicUrlPrefix() + picUrl;
                            }
                            //设置封面图片路径
                            book.setPicUrl(picUrl);
                        }
                    }
                    if (StringUtils.isNotBlank(ruleBean.getScorePatten())) {
                        Pattern scorePatten = PatternFactory.getPattern(ruleBean.getScorePatten());
                        Matcher scoreMatch = scorePatten.matcher(bookDetailHtml);
                        boolean isFindScore = scoreMatch.find();
                        if (isFindScore) {
                            String score = scoreMatch.group(1);
                            //设置评分
                            book.setScore(Float.parseFloat(score));
                        }
                    }
                    if (StringUtils.isNotBlank(ruleBean.getVisitCountPatten())) {
                        Pattern visitCountPatten = PatternFactory.getPattern(ruleBean.getVisitCountPatten());
                        Matcher visitCountMatch = visitCountPatten.matcher(bookDetailHtml);
                        boolean isFindVisitCount = visitCountMatch.find();
                        if (isFindVisitCount) {
                            String visitCount = visitCountMatch.group(1);
                            //设置访问次数
                            book.setVisitCount(Long.parseLong(visitCount));
                        }
                    }

                    String desc = bookDetailHtml.substring(
                        bookDetailHtml.indexOf(ruleBean.getDescStart()) + ruleBean.getDescStart().length());
                    desc = desc.substring(0, desc.indexOf(ruleBean.getDescEnd()));
                    //过滤掉简介中的特殊标签
                    desc = desc.replaceAll("<a[^<]+</a>", "")
                        .replaceAll("<font[^<]+</font>", "")
                        .replaceAll("<p>\\s*</p>", "")
                        .replaceAll("<p>", "")
                        .replaceAll("</p>", "<br/>");
                    //设置书籍简介
                    book.setBookDesc(desc);
                    if (StringUtils.isNotBlank(ruleBean.getStatusPatten())) {
                        Pattern bookStatusPatten = PatternFactory.getPattern(ruleBean.getStatusPatten());
                        Matcher bookStatusMatch = bookStatusPatten.matcher(bookDetailHtml);
                        boolean isFindBookStatus = bookStatusMatch.find();
                        if (isFindBookStatus) {
                            String bookStatus = bookStatusMatch.group(1);
                            if (ruleBean.getBookStatusRule().get(bookStatus) != null) {
                                //设置更新状态
                                book.setBookStatus(ruleBean.getBookStatusRule().get(bookStatus));
                            }
                        }
                    }

                    if (StringUtils.isNotBlank(ruleBean.getUpadateTimePatten()) && StringUtils.isNotBlank(
                        ruleBean.getUpadateTimeFormatPatten())) {
                        Pattern updateTimePatten = PatternFactory.getPattern(ruleBean.getUpadateTimePatten());
                        Matcher updateTimeMatch = updateTimePatten.matcher(bookDetailHtml);
                        boolean isFindUpdateTime = updateTimeMatch.find();
                        if (isFindUpdateTime) {
                            String updateTime = updateTimeMatch.group(1);
                            //设置更新时间
                            book.setLastIndexUpdateTime(
                                new SimpleDateFormat(ruleBean.getUpadateTimeFormatPatten()).parse(updateTime));

                        }
                    }

                }
                if (book.getVisitCount() == null && book.getScore() != null) {
                    //随机根据评分生成访问次数
                    book.setVisitCount(RandomBookInfoUtil.getVisitCountByScore(book.getScore()));
                } else if (book.getVisitCount() != null && book.getScore() == null) {
                    //随机根据访问次数生成评分
                    book.setScore(RandomBookInfoUtil.getScoreByVisitCount(book.getVisitCount()));
                } else if (book.getVisitCount() == null && book.getScore() == null) {
                    //都没有，设置成固定值
                    book.setVisitCount(Constants.VISIT_COUNT_DEFAULT);
                    book.setScore(6.5f);
                }
            }
            if (StringUtils.isNotBlank(book.getBookName())) {
                log.info("crawl: book detail parsed sourceBookId={} title={} author={}", bookId, book.getBookName(),
                    book.getAuthorName());
            } else {
                log.warn("crawl: book title not matched sourceBookId={} url={}", bookId, bookDetailUrl);
            }
        }
        handler.handle(book);
    }

    /**
     * 拉取章节目录与正文，合并为待入库列表后调用 handler；返回是否成功写入至少一章。
     */
    public boolean parseBookIndexAndContent(String sourceBookId, Book book, RuleBean ruleBean,
        Map<Integer, BookIndex> existBookIndexMap, CrawlBookChapterHandler handler) {
        return parseBookIndexAndContent(sourceBookId, book, ruleBean, existBookIndexMap, new ChapterProgress(), handler);
    }

    public boolean parseBookIndexAndContent(String sourceBookId, Book book, RuleBean ruleBean,
        Map<Integer, BookIndex> existBookIndexMap, ChapterProgress progress, CrawlBookChapterHandler handler) {
        int existing = existBookIndexMap.size();
        progress.startScan(existing);
        int added = 0;

        Date currentDate = new Date();

        List<BookIndex> indexList = new ArrayList<>();
        List<BookContent> contentList = new ArrayList<>();
        boolean anyIncrementalSaved = false;
        boolean incompleteChapters = false;
        int deferred = 0;
        int committed = 0;
        long lastProgress = System.nanoTime();
        int latestStoredIndexNum = existBookIndexMap.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
        if (latestStoredIndexNum >= 0) {
            BookIndex tail = existBookIndexMap.get(latestStoredIndexNum);
            book.setLastIndexId(tail.getId());
            book.setLastIndexName(tail.getIndexName());
        }
        //读取目录
        String indexListUrl = ruleBean.getBookIndexUrl().replace("{bookId}", sourceBookId);
        log.info("crawl: fetch chapter index npBookId={} sourceBookId={} title={} {} url={}",
            book.getId(), sourceBookId, book.getBookName(), progress.summary(existing, 0, 0), indexListUrl);
        log.debug("crawl: chapter index request charset={}", ruleBean.getCharset());
        String indexListHtml = crawlHttpClient.get(indexListUrl, ruleBean.getCharset());

        if (indexListHtml == null) {
            log.warn("crawl: chapter index HTML empty npBookId={} sourceBookId={} url={}", book.getId(), sourceBookId,
                indexListUrl);
        }
        if (indexListHtml != null) {
            if (StringUtils.isNotBlank(ruleBean.getBookIndexStart())) {
                indexListHtml = indexListHtml.substring(
                    indexListHtml.indexOf(ruleBean.getBookIndexStart()) + ruleBean.getBookIndexStart().length());
            }

            Pattern indexIdPatten = PatternFactory.getPattern(ruleBean.getIndexIdPatten());
            Matcher indexIdMatch = indexIdPatten.matcher(indexListHtml);

            Pattern indexNamePatten = PatternFactory.getPattern(ruleBean.getIndexNamePatten());
            Matcher indexNameMatch = indexNamePatten.matcher(indexListHtml);

            boolean isFindIndex = indexIdMatch.find() & indexNameMatch.find();

            int indexNum = 0;

            //总字数
            int totalWordCount = book.getWordCount() == null ? 0 : book.getWordCount();

            while (isFindIndex) {

                BookIndex hasIndex = existBookIndexMap.get(indexNum);
                String indexName = indexNameMatch.group(1);

                // 只读取零字数章节，精确匹配，避免误判正常章节或扫描全书正文。
                boolean pending = hasIndex != null && Integer.valueOf(0).equals(hasIndex.getWordCount())
                    && PLACEHOLDER.equals(bookService.readChapterContent(book.getId(), hasIndex));
                if (hasIndex == null || pending || !StringUtils.deleteWhitespace(hasIndex.getIndexName())
                    .equals(StringUtils.deleteWhitespace(indexName))) {

                    String sourceIndexId = indexIdMatch.group(1);
                    String bookContentUrl = ruleBean.getBookContentUrl();
                    int calStart = bookContentUrl.indexOf("{cal_");
                    if (calStart != -1) {
                        //内容页URL需要进行计算才能得到
                        String calStr = bookContentUrl.substring(calStart,
                            calStart + bookContentUrl.substring(calStart).indexOf("}"));
                        String[] calArr = calStr.split("_");
                        int calType = Integer.parseInt(calArr[1]);
                        if (calType == 1) {
                            ///{cal_1_1_3}_{bookId}/{indexId}.html
                            //第一种计算规则，去除第x个参数的最后y个字母
                            int x = Integer.parseInt(calArr[2]);
                            int y = Integer.parseInt(calArr[3]);
                            String calResult;
                            if (x == 1) {
                                calResult = sourceBookId.substring(0, sourceBookId.length() - y);
                            } else {
                                calResult = sourceIndexId.substring(0, sourceBookId.length() - y);
                            }

                            if (calResult.length() == 0) {
                                calResult = "0";

                            }

                            bookContentUrl = bookContentUrl.replace(calStr + "}", calResult);
                        }

                    }

                    String contentUrl = bookContentUrl.replace("{bookId}", sourceBookId)
                        .replace("{indexId}", sourceIndexId);

                    //查询章节内容
                    log.debug("crawl: fetch chapter body indexNum={} url={}", indexNum, contentUrl);
                    String contentHtml = crawlHttpClient.get(contentUrl, ruleBean.getCharset());
                    boolean placeholder = contentHtml != null && contentHtml.contains("正在手打中");
                    if (placeholder) {
                        deferred++;
                        log.info("crawl: placeholder title={} indexNum={} action={}", book.getBookName(), indexNum,
                            hasIndex == null ? "insert" : "keep-existing");
                    }
                    // 源站再次出现占位时不重复写入，也不能覆盖已保存的真实正文。
                    String content = null;
                    if (placeholder && hasIndex == null) {
                        content = PLACEHOLDER;
                    } else if (!placeholder && StringUtils.isNotBlank(contentHtml)) {
                        content = extractChapterContent(contentHtml, ruleBean);
                    }
                    if (StringUtils.isNotBlank(content)) {
                        //插入章节目录和章节内容
                        BookIndex bookIndex = new BookIndex();
                        bookIndex.setIndexName(indexName);
                        bookIndex.setIndexNum(indexNum);
                        int wordCount = placeholder ? 0 : StringUtil.getStrValidWordCount(content);
                        bookIndex.setWordCount(wordCount);

                        BookContent bookContent = new BookContent();
                        bookContent.setContent(content);

                        if (hasIndex != null) {
                            //章节更新
                            bookIndex.setId(hasIndex.getId());
                            bookContent.setIndexId(hasIndex.getId());

                            //计算总字数
                            totalWordCount = (totalWordCount + wordCount - hasIndex.getWordCount());
                        } else {
                            //章节插入
                            //设置目录和章节内容
                            Long indexId = ID_WORKER.nextId();
                            bookIndex.setId(indexId);
                            bookIndex.setBookId(book.getId());

                            bookIndex.setCreateTime(currentDate);

                            bookContent.setIndexId(indexId);

                            //计算总字数
                            totalWordCount += wordCount;
                        }
                        Date savedAt = new Date();
                        bookIndex.setUpdateTime(savedAt);

                        if (incrementalChapterPersist) {
                            book.setWordCount(totalWordCount);
                            // 修订旧章时保留目录中真正的末章，逐章提交期间也不能倒退。
                            if (indexNum >= latestStoredIndexNum) {
                                book.setLastIndexId(bookIndex.getId());
                                book.setLastIndexName(bookIndex.getIndexName());
                                latestStoredIndexNum = indexNum;
                            }
                            book.setLastIndexUpdateTime(savedAt);
                            book.setUpdateTime(savedAt);
                            bookService.appendCrawlChapterChunk(book, bookIndex, bookContent, existBookIndexMap);
                            anyIncrementalSaved = true;
                            committed++;
                            if (hasIndex == null) {
                                added++;
                            }
                            if (committed == 1 || committed % 30 == 0 || System.nanoTime() - lastProgress >= 30_000_000_000L) {
                                lastProgress = System.nanoTime();
                                log.info("crawl: incremental chapter committed npBookId={} sourceBookId={} title={} {}",
                                    book.getId(), sourceBookId, book.getBookName(),
                                    progress.report(indexNum, existing + added, committed, deferred));
                            }
                        } else {
                            if (hasIndex == null) {
                                added++;
                            }
                            indexList.add(bookIndex);
                            contentList.add(bookContent);
                            if (indexNum > 0 && indexNum % 30 == 0) {
                                log.info(
                                    "crawl: chapter progress npBookId={} sourceBookId={} title={} 目录位置={} 待提交={} {}",
                                    book.getId(), sourceBookId, book.getBookName(), indexNum + 1, indexList.size(),
                                    progress.summary(existing, 0, deferred));
                            }
                        }

                    } else if (!placeholder) {
                        incompleteChapters = true;
                        log.warn("crawl: chapter fetch failed npBookId={} title={} indexNum={} url={}",
                            book.getId(), book.getBookName(), indexNum, contentUrl);
                    }

                    maybeHumanGapAfterChapterBodyRequest();

                }
                indexNum++;
                isFindIndex = indexIdMatch.find() & indexNameMatch.find();
            }

            log.info(
                "crawl: chapter index scan done npBookId={} sourceBookId={} title={} 扫描章节={} 待提交={} {}",
                book.getId(), sourceBookId, book.getBookName(), indexNum, indexList.size(),
                progress.summary(incrementalChapterPersist ? existing + added : existing, committed, deferred));

            if (deferred > 0) {
                log.warn("crawl: retry placeholders on next book scan npBookId={} title={} deferred={}",
                    book.getId(), book.getBookName(), deferred);
            }
            if (incompleteChapters || indexNum == 0) {
                log.warn("crawl: book incomplete, keep persisted chapters for resume npBookId={} title={}",
                    book.getId(), book.getBookName());
                return false;
            }

            if (incrementalChapterPersist) {
                if (anyIncrementalSaved) {
                    log.info("crawl: book updated npBookId={} title={} lastChapter={} updateTime={}",
                        book.getId(), book.getBookName(), book.getLastIndexName(), book.getLastIndexUpdateTime());
                    return true;
                }
                if (bookService.bookExistsById(book.getId())) {
                    log.info(
                        "crawl: incremental: scan finished, no new chapters to persist npBookId={} sourceBookId={} title={}",
                        book.getId(), sourceBookId, book.getBookName());
                    return true;
                }
                log.warn(
                    "crawl: incremental: no chapters persisted and book row absent (empty index, placeholder body, or fetch failure) npBookId={} sourceBookId={} title={}",
                    book.getId(), sourceBookId, book.getBookName());
                return false;
            }

            if (indexList.isEmpty() && bookService.bookExistsById(book.getId())) {
                log.info("crawl: book checked, no changed chapters npBookId={} title={}",
                    book.getId(), book.getBookName());
                return true;
            }

            if (!indexList.isEmpty() && indexList.get(indexList.size() - 1).getIndexNum() >= latestStoredIndexNum) {
                //如果有爬到最新章节，则设置小说主表的最新章节信息
                //获取爬取到的最新章节
                BookIndex lastIndex = indexList.get(indexList.size() - 1);
                book.setLastIndexId(lastIndex.getId());
                book.setLastIndexName(lastIndex.getIndexName());
                book.setLastIndexUpdateTime(currentDate);

            }
            book.setWordCount(totalWordCount);
            book.setUpdateTime(currentDate);

            if (indexList.size() == contentList.size() && indexList.size() > 0) {

                log.info("crawl: persist chapters callback npBookId={} sourceBookId={} title={} chapterCount={}",
                    book.getId(), sourceBookId, book.getBookName(), indexList.size());
                handler.handle(new ChapterBean() {{
                    setBookIndexList(indexList);
                    setBookContentList(contentList);
                }});

                log.info("crawl: book updated npBookId={} title={} lastChapter={} {} updateTime={}",
                    book.getId(), book.getBookName(), book.getLastIndexName(), progress.summary(existing + added, indexList.size(), deferred),
                    book.getLastIndexUpdateTime());

                return true;

            }
            if (indexList.size() != contentList.size()) {
                log.warn(
                    "crawl: index/content size mismatch, skip batch npBookId={} sourceBookId={} indexSize={} contentSize={}",
                    book.getId(), sourceBookId, indexList.size(), contentList.size());
            }

        }

        log.warn(
            "crawl: no chapters to persist (empty index HTML, placeholder text, or size mismatch) npBookId={} sourceBookId={} title={}",
            book.getId(), sourceBookId, book.getBookName());
        handler.handle(new ChapterBean() {{
            setBookIndexList(new ArrayList<>(0));
            setBookContentList(new ArrayList<>(0));
        }});
        return false;

    }

    private void maybeHumanGapAfterChapterBodyRequest() {
        if (!chapterHumanGapEnabled || Boolean.TRUE.equals(SINGLE_BOOK_TASK_CRAWL.get())) {
            return;
        }
        int lo = Math.min(chapterHumanGapMinMs, chapterHumanGapMaxMs);
        int hi = Math.max(chapterHumanGapMinMs, chapterHumanGapMaxMs);
        if (lo < 0) {
            lo = 0;
        }
        if (hi < 0) {
            return;
        }
        int span = hi - lo;
        long ms = span <= 0 ? lo : lo + (long) ThreadLocalRandom.current().nextInt(span + 1);
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private String extractChapterContent(String contentHtml, RuleBean ruleBean) {
        String content = contentHtml.substring(
            contentHtml.indexOf(ruleBean.getContentStart()) + ruleBean.getContentStart().length());
        content = content.substring(0, content.indexOf(ruleBean.getContentEnd()));
        // 小说内容过滤
        String filterContent = ruleBean.getFilterContent();
        if (StringUtils.isNotBlank(filterContent)) {
            String[] filterRules = filterContent.replace("\r\n", "\n").split("\n");
            for (String filterRule : filterRules) {
                if (StringUtils.isNotBlank(filterRule)) {
                    content = content.replaceAll(filterRule, "");
                }
            }
        }
        return content;
    }
}
