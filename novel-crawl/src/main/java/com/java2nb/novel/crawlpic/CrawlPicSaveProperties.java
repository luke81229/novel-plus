package com.java2nb.novel.crawlpic;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 与 novel-front 的 {@code pic.save.*} 对齐：type=1 保留网络封面；type=2 入库后异步转存（本地或 OSS）。
 */
@Data
@ConfigurationProperties(prefix = "pic.save")
public class CrawlPicSaveProperties {

    /**
     * 1：不转存，使用采集到的网络地址；2：异步下载并写入本地路径或 OSS URL。
     */
    private int type = 1;

    /**
     * local：与 front 一致，落盘并写 {@code /localPic/...}；OSS：先落临时文件再上传 novel.file 对应 bucket。
     */
    private String storage = "local";

    /**
     * 本地根路径（与 front {@code pic.save.path} 相同语义），storage=local 或 OSS 临时文件时必填。
     */
    private String path;

    /**
     * 应用启动后：扫描主库 {@code crawl_xiaoshuo_novel_map} 中 {@code cover_downloaded} 未标记为成功的行，
     * 按 {@code np_book_id} 入队异步封面转存（与采集提交后逻辑一致）。仅 {@code type=2} 时 {@link CrawlBookPicPersistService} 存在方生效。
     */
    private boolean startupRetryMapCovers = true;

    /**
     * 启动时单次 SQL 拉取并入队的最大条数，避免表过大时扫描过久。
     */
    private int startupRetryMapCoversMax = 500;
}
