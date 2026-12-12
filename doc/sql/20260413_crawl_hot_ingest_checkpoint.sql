-- novel_plus：热度入库断点（崩溃/重启后可续跑；须 xiaoshuodb.sync.enabled）
-- 在主库执行（与 crawl_xiaoshuo_novel_map 同库）

CREATE TABLE IF NOT EXISTS `crawl_hot_ingest_checkpoint` (
  `id` BIGINT NOT NULL COMMENT '固定为 1，单行',
  `source_id` INT NULL COMMENT '爬虫源 id',
  `batch_limit` INT NOT NULL DEFAULT 0 COMMENT '本批 LIMIT',
  `cat_id` INT NOT NULL DEFAULT 0 COMMENT '写入 novel_plus 的 cat_id',
  `next_row_index` INT NOT NULL DEFAULT 0 COMMENT '下一条待处理在老榜结果中的下标，从 0 开始',
  `row_count` INT NOT NULL DEFAULT 0 COMMENT '本批榜单总条数',
  `status` VARCHAR(16) NOT NULL DEFAULT 'DONE' COMMENT 'RUNNING DONE STOPPED',
  `row_phase` VARCHAR(24) NOT NULL DEFAULT 'LIST' COMMENT 'LIST行间 INGEST采主库 LEGACY老库+热度映射 COVER封面',
  `inflight_row_index` INT NULL COMMENT 'row_phase 非 LIST 时对应老榜下标',
  `inflight_xs_novel_id` INT NULL DEFAULT NULL COMMENT '老站 novel.id，重启按锚对齐榜单行',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='xiaoshuodb 热度入库断点';

INSERT IGNORE INTO `crawl_hot_ingest_checkpoint` (`id`, `source_id`, `batch_limit`, `cat_id`, `next_row_index`, `row_count`, `status`, `row_phase`, `inflight_row_index`, `inflight_xs_novel_id`)
VALUES (1, NULL, 0, 0, 0, 0, 'DONE', 'LIST', NULL, NULL);
