package com.java2nb.novel.utils;

import com.java2nb.novel.core.utils.HttpUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Random;

/**
 * @author Administrator
 */
@Slf4j
@Component
public class CrawlHttpClient {

    @Value("${crawl.interval.min}")
    private Integer intervalMin;

    @Value("${crawl.interval.max}")
    private Integer intervalMax;

    private final Random random = new Random();

    private static final ThreadLocal<Integer> RETRY_COUNT = new ThreadLocal<>();

    private static final ThreadLocal<Integer> POST_RETRY_COUNT = new ThreadLocal<>();

    public String get(String url, String charset) {
        if (Objects.nonNull(intervalMin) && Objects.nonNull(intervalMax) && intervalMax > intervalMin) {
            try {
                Thread.sleep(random.nextInt(intervalMax - intervalMin + 1) + intervalMin);
            } catch (InterruptedException e) {
                log.error(e.getMessage(), e);
            }
        }
        String body = HttpUtil.getByHttpClientWithChrome(url, charset);
        if (Objects.isNull(body) || body.length() < Constants.INVALID_HTML_LENGTH) {
            return processErrorHttpResult(url, charset);
        }
        //成功获得html内容
        return body;
    }

    private String processErrorHttpResult(String url, String charset) {
        Integer count = RETRY_COUNT.get();
        if (count == null) {
            count = 0;
        }
        if (count < Constants.HTTP_FAIL_RETRY_COUNT) {
            RETRY_COUNT.set(++count);
            return get(url, charset);
        }
        RETRY_COUNT.remove();
        return null;
    }

    /**
     * POST 表单（application/x-www-form-urlencoded），间隔与重试策略与 {@link #get} 一致。
     */
    public String post(String url, String formBody, String charset) {
        if (Objects.nonNull(intervalMin) && Objects.nonNull(intervalMax) && intervalMax > intervalMin) {
            try {
                Thread.sleep(random.nextInt(intervalMax - intervalMin + 1) + intervalMin);
            } catch (InterruptedException e) {
                log.error(e.getMessage(), e);
            }
        }
        String body = HttpUtil.postByHttpClientWithChrome(url, formBody, charset);
        if (Objects.isNull(body) || body.length() < Constants.INVALID_HTML_LENGTH) {
            return processErrorHttpPostResult(url, formBody, charset);
        }
        POST_RETRY_COUNT.remove();
        return body;
    }

    private String processErrorHttpPostResult(String url, String formBody, String charset) {
        Integer count = POST_RETRY_COUNT.get();
        if (count == null) {
            count = 0;
        }
        if (count < Constants.HTTP_FAIL_RETRY_COUNT) {
            POST_RETRY_COUNT.set(++count);
            return post(url, formBody, charset);
        }
        POST_RETRY_COUNT.remove();
        return null;
    }

}
