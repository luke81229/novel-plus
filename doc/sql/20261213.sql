-- 在 novel_plus 主库执行。两个字段独立可选，NULL 或空白表示关闭。
-- 仅允许可信管理员写入，内容会在全站页面原样执行。修改后重启 novel-front。
-- 可重复执行，不覆盖原有配置。

SET @website_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'website_info' AND column_name = 'head_code'),
    'SELECT 1',
    'ALTER TABLE `website_info` ADD COLUMN `head_code` TEXT NULL COMMENT ''可选，紧跟 <head> 的可信 HTML'''
);
PREPARE website_stmt FROM @website_ddl;
EXECUTE website_stmt;
DEALLOCATE PREPARE website_stmt;

SET @website_ddl = IF(
    EXISTS (SELECT 1 FROM information_schema.columns
            WHERE table_schema = DATABASE() AND table_name = 'website_info' AND column_name = 'body_code'),
    'SELECT 1',
    'ALTER TABLE `website_info` ADD COLUMN `body_code` TEXT NULL COMMENT ''可选，紧跟 <body> 的可信 HTML'''
);
PREPARE website_stmt FROM @website_ddl;
EXECUTE website_stmt;
DEALLOCATE PREPARE website_stmt;

-- 可选示例：将 Google 代码写入 head_code，保留 body_code 原值。
-- 如需启用，请确认站点 ID 和容器 ID，仅取消下方 UPDATE 到 WHERE 各行的注释。
-- 执行前请备份已有 head_code，执行后重启 novel-front。
-- UPDATE website_info
-- SET head_code = '<script async src="https://www.googletagmanager.com/gtm.js?id=GTM-W52BSPGH"></script>
-- <script>
--   window.dataLayer = window.dataLayer || [];
--   function gtag(){dataLayer.push(arguments);}
--   gtag(''js'', new Date());
-- </script>'
-- WHERE id = 1;
