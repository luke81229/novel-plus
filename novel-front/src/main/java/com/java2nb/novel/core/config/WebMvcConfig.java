package com.java2nb.novel.core.config;

import com.java2nb.novel.core.converter.DateConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.servlet.resource.ResourceHttpRequestHandler;
import org.springframework.web.util.DisconnectedClientHelper;
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver;

import java.util.List;

/**
 * @author xiongxiaoyang
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(WebMvcConfig.class);

    // 某些外置主题仅包含首页。先匹配外置文件，再使用打包的阅读页等模板。
    @Bean
    @Profile("prod")
    public SpringResourceTemplateResolver bundledTemplateResolver(
        @Qualifier("defaultTemplateResolver") SpringResourceTemplateResolver external) {
        if (external.getOrder() == null) {
            external.setOrder(1);
        }
        var resolver = new SpringResourceTemplateResolver();
        resolver.setPrefix("classpath:/templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCheckExistence(true);
        resolver.setOrder(external.getOrder() + 1);
        return resolver;
    }

    @Override
    public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
        // 静态资源已经使用输出流，断连后不能再让全局异常处理器用 Writer 渲染 HTML。
        resolvers.add(0, (request, response, handler, ex) -> {
            if (!(handler instanceof ResourceHttpRequestHandler)) {
                return null;
            }
            if (ex instanceof NoResourceFoundException) {
                log.info("Static resource 404 {} {}", request.getMethod(), request.getRequestURI());
                response.setStatus(404);
                return new ModelAndView();
            }
            if (DisconnectedClientHelper.isClientDisconnectedException(ex)) {
                log.info("Static resource client disconnected {} {} ({})",
                    request.getMethod(), request.getRequestURI(), ex.getClass().getSimpleName());
                return new ModelAndView();
            }
            return null;
        });
    }

    // 生产环境使用外置主题，语言资源始终从 JAR 中读取。
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/novel-ui/**").addResourceLocations("classpath:/novel-ui/");
    }

    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(new DateConverter());
    }
}
