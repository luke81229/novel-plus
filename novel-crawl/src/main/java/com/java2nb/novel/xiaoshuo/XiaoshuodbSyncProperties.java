package com.java2nb.novel.xiaoshuo;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 采集入库 novel_plus 后，异步同步到老站库 xiaoshuodb 的配置。
 */
@Data
@ConfigurationProperties(prefix = "xiaoshuodb.sync")
public class XiaoshuodbSyncProperties {

    /**
     * 是否开启老库同步（关闭时不创建第二数据源、不调度任务）。
     */
    private boolean enabled = false;

    /**
     * 老库 schema 名（用于 SQL 中 `schema`.table）。
     */
    private String legacySchema = "xiaoshuodb";

    /**
     * 章节 note 中阅读页 URL 前缀，须以 / 结尾，例如 https://xiaoweinovel.com/
     */
    private String readUrlPrefix = "https://xiaoweinovel.com/";

    /**
     * 老库 site_id / novel.source_id 写入值。
     */
    private int siteId = 33;

    /**
     * 是否在 novel_plus 库写入 np_book_id ↔ xs_novel_id 映射表（需执行 doc/sql 脚本建表）。
     */
    private boolean persistMapping = true;

    /**
     * 为 true 且 {@link #persistMapping} 为 true 时：若主库 {@code crawl_xiaoshuo_novel_map} 已存在该 {@code np_book_id}，
     * 则整次老库同步直接跳过（防重复写入）。连载期间仍需把新章节同步到老库时请设为 false。
     */
    private boolean skipIfAlreadyMapped = false;

    /**
     * 与 {@link #skipIfAlreadyMapped}、{@link #persistMapping} 配合：映射表<strong>无</strong>该行时，
     * 若老库任意 {@code chapter_*} 中已存在 {@code site_id = siteId}（默认 33）且 {@code note} 同时包含
     * {@link #readUrlPrefix} 域名片段与 {@code /book/{np_book_id}/}，则视为已向老站同步过章节并跳过本次同步，
     * 并写入映射表（不依赖书名作者匹配）。
     */
    private boolean skipIfLegacyChapterNoteContainsNpBookUrl = true;

    /**
     * 为 true 且命中<strong>已存在</strong>老库 {@code novel}（非本事务内新建）时：仅向 {@code chapter_*} 插入
     * 老库中尚不存在的章节行（按 note 中 novel_plus.book_index.id 判断），不再先按 note 前缀整段 DELETE。
     * 新书（本事务内 INSERT novel）仍全量写入章节。
     */
    private boolean incrementalChapterSync = true;

    /** 同一本书的异步提交通知合并窗口；同步中有新提交时，完成后再等待一个窗口补同步。 */
    private long asyncSyncIntervalMs = 30_000L;

    /**
     * 与 {@link #incrementalChapterSync} 同时生效：仅当<strong>两种判定同时成立</strong>时才跳过
     * {@code SELECT chapter_*.note} 扫描——(1) 老库 {@code novel.last_chapter_id}/{@code last_chapter_name}
     * 与 novel_plus 末章一致；(2) 对应 {@code chapter_*} 在相同 {@code note} 前缀下
     * {@code MAX(order_id)} 等于末章 {@code order_id} 且 {@code COUNT(*)} 等于主库目录条数。
     * 若经常修正中间章节或 note，请设为 false。
     */
    private boolean skipIncrementalChapterScanWhenNovelLastChapterMatches = true;

    /**
     * 按老站访问量从源站 POST 搜索并入库 novel_plus 时的默认参数（见 {@code XiaoshuodbHotIngestService}）。
     */
    private final HotIngest hotIngest = new HotIngest();

    /**
     * 老库 JDBC（仅在 enabled=true 时使用）。
     */
    private final Datasource datasource = new Datasource();

    /**
     * 老库 {@code novel} 新插入时的默认数值/枚举（与 PTcms 老表字段一致，可按环境改）。
     */
    private final NovelInsertDefaults novelDefaults = new NovelInsertDefaults();

    /**
     * novel_plus {@code book.cat_id}（对应 {@code book_category.id}）→ 老库 {@code novel.channel_id} / {@code novel.category_id}。
     * 有匹配规则时优先用规则；无匹配且 {@code book.work_direction} 有值时仅用男/女推断 channel，分类仍用 {@link #novelDefaults}。
     */
    private List<CatMappingRule> catMapping = new ArrayList<>();

    /**
     * 按 novel_plus 分类主键解析老库 channel/category。
     */
    public Optional<CatMappingRule> findMappingByCatId(Integer catId) {
        if (catId == null || catMapping == null || catMapping.isEmpty()) {
            return Optional.empty();
        }
        return catMapping.stream().filter(r -> r.getCatId() == catId).findFirst();
    }

    @Data
    public static class HotIngest {
        /** 未传 catId 时写入 novel_plus 的 book.cat_id */
        private int defaultCatId = 1;
        /** 单次任务最多处理的老站书籍条数（防止一次拉全库） */
        private int maxBatch = 50;
        /**
         * 为 true 时：应用启动后若 {@code crawl_hot_ingest_checkpoint} 为 RUNNING 且仍有未处理下标，则自动入队续跑（须已建表）。
         */
        private boolean resumeOnStartup = true;
    }

    @Data
    public static class CatMappingRule {
        /** novel_plus.book.cat_id，与 book_category.id 一致 */
        private int catId;
        /** 老库 category.id：1 男生 2 女生 */
        private int channelId;
        /** 老库二级分类 category.id（pid=1 或 2） */
        private int categoryId;
        /** 可选；不配置则用 novel-defaults.sub-category-id */
        private Integer subCategoryId;
    }

    @Data
    public static class Datasource {
        private String url;
        private String username;
        private String password;
        private String driverClassName = "com.mysql.cj.jdbc.Driver";
        /** Hikari 保活与池大小（远程 MySQL 建议显式配置）。 */
        private final Pool pool = new Pool();
    }

    @Data
    public static class Pool {
        private int maximumPoolSize = 5;
        private int minimumIdle = 1;
        private long connectionTimeoutMs = 30_000L;
        /** 连接最大存活时间，应小于 MySQL wait_timeout。 */
        private long maxLifetimeMs = 600_000L;
        /** idle 连接保活 ping 间隔。 */
        private long keepaliveTimeMs = 60_000L;
        private long idleTimeoutMs = 120_000L;
    }

    @Data
    public static class NovelInsertDefaults {
        /**
         * 老库 {@code category} 一级频道：1=男生(boy)，2=女生(girl)，对应 {@code novel.channel_id}。
         */
        private int channelId = 1;
        /**
         * 老库 {@code category.id}（二级分类，{@code pid} 为 1 或 2）。须与库内数据一致，例如：
         * 3玄幻、5武侠、6仙侠、7都市、8历史、9军事、10游戏、11竞技、12科幻、13灵异、14其他；
         * 女频 15总裁豪门…26其他类型。写入 {@code novel.category_id}。
         */
        private int categoryId = 3;
        private int subCategoryId = 0;
        /** 是否完本：0 连载 1 完本 */
        private int isOver = 0;
        private int pushId = 0;
        /**
         * 仅用于「刚 INSERT novel」时的占位；同一事务内随后会改为
         * <strong>当前 novel_plus 目录条数（章节总数）</strong>，并在写完 {@code chapter_*} 后再次与 MAX(order_id) 对齐。
         */
        private int orderId = 0;
        /** 插入 novel 初始 source_id，后续 UPDATE 仍会设为 siteId */
        private int sourceId = 33;
        private int numAllvisit;
        private int numMonthvisit;
        private int numWeekvisit;
        private int numDayvisit;
        private int numVote;
        private int numMonthvote;
        private int numWeekvote;
        private int numDayvote;
        private int numDown;
        private int numMark;
        private int numMonthmark;
        private int numWeekmark;
        private int numDaymark;
        private int numComment;
        private int numStarScore;
        private int numStarTime;
        /** novel.status */
        private int status = 1;
        /** novel.type */
        private int type;
        /**
         * 若配置非空，则新书 INSERT 使用该拼音；为空时新书用 {@code np}{@code book.id} 占位以满足老库 {@code pinyin} 唯一索引。
         * 已存在老书命中时，同步过程<strong>不会</strong>修改 {@code novel.pinyin}（仅更新末章相关字段）。
         */
        private String pinyin;
        private String caption = "";
    }
}
