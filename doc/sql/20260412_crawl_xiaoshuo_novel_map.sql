-- novel_plus 库：采集同步到老站 xiaoshuodb 后的 book.id ↔ novel.id 映射（可选，便于排查与加速）
-- 执行前请确认连接的是 novel_plus 所在库
-- 若表已在旧脚本下创建、缺少下列列，请在本库对该表执行与下述 CREATE 一致的 ADD COLUMN（CREATE IF NOT EXISTS 不会改已有表结构）
-- 涉及：cover_downloaded、xs_num_allvisit、xs_order_id、xs_hot_rank、xs_search_key、crawl_last_saved_index_num、np_source_pic_url
-- 已有表缺列时（CREATE IF NOT EXISTS 不会补列）可执行：
-- ALTER TABLE crawl_xiaoshuo_novel_map ADD COLUMN crawl_last_saved_index_num INT NULL DEFAULT NULL COMMENT '主库已落库的最末章节序号 book_index.index_num（断章续采观测用）' AFTER xs_search_key;
-- ALTER TABLE crawl_xiaoshuo_novel_map ADD COLUMN np_source_pic_url VARCHAR(2048) NULL DEFAULT NULL COMMENT 'novel_plus 侧采集源站封面 URL 快照（book.pic_url 已换成本地后仍可按此续下）' AFTER crawl_last_saved_index_num;

CREATE TABLE IF NOT EXISTS `crawl_xiaoshuo_novel_map` (
  `np_book_id` BIGINT NOT NULL COMMENT 'novel_plus.book.id',
  `xs_novel_id` INT NOT NULL COMMENT 'xiaoshuodb.novel.id；0 表示仅封面流程插入的占位行，待老库同步后改为真实 id',
  `cover_downloaded` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '采集异步封面是否已落盘过（1=不再重复下载）',
  `xs_num_allvisit` BIGINT NULL DEFAULT NULL COMMENT '老站 novel.num_allvisit 快照',
  `xs_order_id` INT NULL DEFAULT NULL COMMENT '老站 novel.order_id 快照',
  `xs_hot_rank` INT NULL DEFAULT NULL COMMENT '按访问量同步批次内名次（非热度任务可空）',
  `xs_search_key` VARCHAR(512) NULL DEFAULT NULL COMMENT 'POST 搜索使用的 keyword',
  `crawl_last_saved_index_num` INT NULL DEFAULT NULL COMMENT '主库已落库的最末章节序号 book_index.index_num（断章续采观测用）',
  `np_source_pic_url` VARCHAR(2048) NULL DEFAULT NULL COMMENT 'novel_plus 侧采集源站封面 URL 快照（book.pic_url 已换成本地后仍可按此续下）',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`np_book_id`),
  KEY `idx_xs_novel` (`xs_novel_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='novel_plus 与老站 novel 主键映射';
