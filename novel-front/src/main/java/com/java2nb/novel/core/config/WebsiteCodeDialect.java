package com.java2nb.novel.core.config;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.thymeleaf.dialect.IPostProcessorDialect;
import org.thymeleaf.engine.AbstractTemplateHandler;
import org.thymeleaf.model.IOpenElementTag;
import org.thymeleaf.postprocessor.IPostProcessor;
import org.thymeleaf.postprocessor.PostProcessor;
import org.thymeleaf.templatemode.TemplateMode;

import java.util.Map;
import java.util.Set;

/**
 * 启动时读取一次站长维护的可信 HTML。仅在最终输出时写入，不作为 Thymeleaf 表达式解析。
 * 使用独立查询，避免将可执行脚本暴露给通用网站信息编辑接口。
 */
@Component
public class WebsiteCodeDialect implements IPostProcessorDialect {
    private final String head;
    private final String body;

    public WebsiteCodeDialect(JdbcTemplate jdbc) {
        // 兼容尚未执行增量 SQL 的旧库及没有站点记录的安装环境。
        var rows = jdbc.queryForList("SELECT * FROM website_info WHERE id = 1");
        Map<String, Object> site = rows.isEmpty() ? Map.of() : rows.get(0);
        head = snippet(site.get("head_code"));
        body = snippet(site.get("body_code"));
    }

    private static String snippet(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    @Override
    public String getName() {
        return "Website HTML";
    }

    @Override
    public int getDialectPostProcessorPrecedence() {
        return 1000;
    }

    @Override
    public Set<IPostProcessor> getPostProcessors() {
        if (head == null && body == null) {
            return Set.of();
        }
        return Set.of(new PostProcessor(TemplateMode.HTML, Handler.class, 1000));
    }

    // Thymeleaf 为每次渲染创建独立的处理器，公共片段和重复标签不会重复插入。
    public static final class Handler extends AbstractTemplateHandler {
        private boolean headSeen;
        private boolean bodySeen;

        @Override
        public void handleOpenElement(IOpenElementTag tag) {
            super.handleOpenElement(tag);
            String name = tag.getElementCompleteName();
            if (!headSeen && "head".equalsIgnoreCase(name)) {
                headSeen = true;
                writeCode(settings().head);
            } else if (!bodySeen && "body".equalsIgnoreCase(name)) {
                bodySeen = true;
                writeCode(settings().body);
            }
        }

        private WebsiteCodeDialect settings() {
            return getContext().getConfiguration().getDialectsOfType(WebsiteCodeDialect.class).iterator().next();
        }

        private void writeCode(String html) {
            if (html != null) {
                super.handleText(getContext().getModelFactory().createText(html));
            }
        }
    }
}
