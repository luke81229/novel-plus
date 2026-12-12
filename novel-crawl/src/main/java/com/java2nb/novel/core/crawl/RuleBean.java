package com.java2nb.novel.core.crawl;

import com.java2nb.novel.utils.Constants;
import lombok.Data;

import java.util.Map;

/**
 * 爬虫解析规则bean
 *
 * @author Administrator
 */
@Data
public class RuleBean {

    /**
     * 网页字符编码
     */
    private String charset = Constants.CRAWL_DEFAULT_CHARSET;


    /**
     * 小说更新列表url
     */
    private String updateBookListUrl;

    /**
     * 分类列表页URL规则
     */
    private String bookListUrl;

    private Map<String, String> catIdRule;

    private Map<String, Byte> bookStatusRule;

    private String bookIdPatten;
    private String pagePatten;
    private String totalPagePatten;
    private String bookDetailUrl;
    private String bookNamePatten;
    private String authorNamePatten;
    private String picUrlPatten;
    private String statusPatten;
    private String scorePatten;
    private String visitCountPatten;
    private String descStart;
    private String descEnd;
    private String upadateTimePatten;
    private String upadateTimeFormatPatten;
    private String bookIndexUrl;
    private String indexIdPatten;
    private String indexNamePatten;
    private String bookContentUrl;
    private String contentStart;
    private String contentEnd;


    private String picUrlPrefix;

    private String bookIndexStart;

    private String filterContent;

    // ---------- 老站热度 → 源站 POST 搜索（可选；与 parseBookList 独立） ----------

    /**
     * POST 搜索页完整 URL，例如 {@code http://www.xbiqugu.la/modules/article/waps.php}。
     */
    private String searchPostUrl;

    /**
     * {@code application/x-www-form-urlencoded} 请求体模板；{@code {keyword}} 会被替换为
     * {@link java.net.URLEncoder#encode(String, java.nio.charset.Charset) UTF-8} 后的书名（与老站 {@code novel.name} 一致）。
     * 示例：{@code searchkey={keyword}}
     */
    private String searchPostFormTemplate;

    /**
     * 搜索页 HTML 字符编码；不填则用 {@link #charset}。
     */
    private String searchPostCharset;

    /**
     * 在搜索结果 HTML 上反复 {@link java.util.regex.Matcher#find()}：第 1 捕获组为<strong>源站小说 ID</strong>（与 {@link #bookDetailUrl} 中 id 一致），
     * 第 2 捕获组为<strong>展示书名</strong>（须与老站 {@code novel.name} 完全一致才采用该 id）。
     */
    private String searchResultEntryPatten;


}
