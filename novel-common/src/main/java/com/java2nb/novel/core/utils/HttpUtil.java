package com.java2nb.novel.core.utils;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author Administrator
 */
@Slf4j
public class HttpUtil {

    private static final String DEFAULT_CHARSET = "utf-8";

    private static final String CHROME_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/87.0.0.0 Safari/537.36";

    private static final Map<String, RestTemplate> REST_TEMPLATE_MAP = new ConcurrentHashMap<>();

    public static String getByHttpClientWithChrome(String url, String charset) {
        log.debug("Get url：{}", url);
        if (!Charset.isSupported(charset)) {
            log.error("字符编码{}无效！", charset);
            return null;
        }
        RestTemplate restTemplate = REST_TEMPLATE_MAP.computeIfAbsent(charset,
            k -> RestTemplates.newInstance(charset));
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.add("user-agent", CHROME_USER_AGENT);
            HttpEntity<String> requestEntity = new HttpEntity<>(null, headers);
            ResponseEntity<String> forEntity = restTemplate.exchange(url, HttpMethod.GET, requestEntity,
                String.class);
            log.debug("Response code：{}", forEntity.getStatusCode());
            if (forEntity.getStatusCode() == HttpStatus.OK) {
                return forEntity.getBody();
            } else {
                return null;
            }
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return null;
        }
    }

    public static String getByHttpClientWithChrome(String url) {
        return getByHttpClientWithChrome(url, DEFAULT_CHARSET);
    }

    /**
     * POST {@code application/x-www-form-urlencoded}，与 GET 使用同一套 RestTemplate/Charset。
     *
     * @param url     完整 URL
     * @param formBody 已编码好的表单串，如 {@code searchkey=%E4%B8%AD%E6%96%87}
     * @param charset 用于校验 Charset 及 Content-Type 中的 charset
     */
    public static String postByHttpClientWithChrome(String url, String formBody, String charset) {
        log.debug("Post url：{}", url);
        if (!Charset.isSupported(charset)) {
            log.error("字符编码{}无效！", charset);
            return null;
        }
        RestTemplate restTemplate = REST_TEMPLATE_MAP.computeIfAbsent(charset,
            k -> RestTemplates.newInstance(charset));
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.parseMediaType("application/x-www-form-urlencoded;charset=" + charset));
            headers.add(HttpHeaders.ACCEPT, "*/*");
            headers.add("user-agent", CHROME_USER_AGENT);
            HttpEntity<String> requestEntity = new HttpEntity<>(formBody, headers);
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.POST, requestEntity, String.class);
            log.debug("Response code：{}", response.getStatusCode());
            if (response.getStatusCode() == HttpStatus.OK) {
                return response.getBody();
            }
            return null;
        } catch (Exception e) {
            log.error(e.getMessage(), e);
            return null;
        }
    }

    /** 使用 UTF-8 作为表单与响应字符集。 */
    public static String postByHttpClientWithChromeUtf8(String url, String formBody) {
        return postByHttpClientWithChrome(url, formBody, StandardCharsets.UTF_8.name());
    }

}
