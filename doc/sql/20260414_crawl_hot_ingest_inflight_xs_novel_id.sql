-- 已有库：为热度断点增加老站书锚（重启后按 xs_novel_id 对齐榜单行）
-- 新库请直接使用更新后的 doc/sql/20260413_crawl_hot_ingest_checkpoint.sql 建表

ALTER TABLE `crawl_hot_ingest_checkpoint`
  ADD COLUMN `inflight_xs_novel_id` INT NULL DEFAULT NULL COMMENT '老站 novel.id，与 inflight_row_index 同时写入' AFTER `inflight_row_index`;
