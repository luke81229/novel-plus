-- 在 novel_plus 主库执行后重启 novel-front。可重复执行，保留已有数据和开关。
-- 按 Asia/Shanghai 自然日统计；累计为每天去重人数之和。明细只保留今天和昨天。
CREATE TABLE IF NOT EXISTS site_visit_event (
    visit_day DATE NOT NULL,
    slot_key CHAR(64) CHARACTER SET ascii NOT NULL,
    chapter_key CHAR(64) CHARACTER SET ascii NOT NULL,
    person_key CHAR(64) CHARACTER SET ascii NOT NULL,
    last_seen BIGINT NOT NULL COMMENT '最近活跃时间，Unix 毫秒',
    PRIMARY KEY (visit_day, slot_key, chapter_key),
    KEY idx_visit_active (last_seen, person_key)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS site_visit_daily (
    visit_day DATE NOT NULL PRIMARY KEY,
    visitors BIGINT NOT NULL,
    chapter_reads BIGINT NOT NULL
) ENGINE=InnoDB;

SET @visitor_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema = DATABASE()
            AND table_name = 'website_info' AND column_name = 'visitor_stats'),
    'SELECT 1',
    'ALTER TABLE website_info ADD COLUMN visitor_stats INT NOT NULL DEFAULT 2 COMMENT ''0关闭，1只统计，2统计并展示，修改后重启前端'''
);
PREPARE visitor_stmt FROM @visitor_ddl;
EXECUTE visitor_stmt;
DEALLOCATE PREPARE visitor_stmt;

-- 可选：只采集不公开数字。恢复显示将 1 改成 2，停用改成 0。
-- UPDATE website_info SET visitor_stats = 1 WHERE id = 1;
