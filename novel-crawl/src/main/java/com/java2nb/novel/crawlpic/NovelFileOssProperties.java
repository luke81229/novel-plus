package com.java2nb.novel.crawlpic;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 与 novel-front {@code OssProperties} / {@code application-oss.yml} 的 {@code novel.file.*} 对齐。
 */
@Data
@ConfigurationProperties(prefix = "novel.file")
public class NovelFileOssProperties {

    private String endpoint;
    private String keyId;
    private String keySecret;
    private String fileHost;
    private String bucketName;
    private String webUrl;
}
