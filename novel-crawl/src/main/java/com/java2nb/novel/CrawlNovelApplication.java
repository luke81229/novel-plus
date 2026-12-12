package com.java2nb.novel;

import lombok.extern.slf4j.Slf4j;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import com.java2nb.novel.crawlpic.CrawlPicSaveProperties;
import com.java2nb.novel.crawlpic.NovelFileOssProperties;
import com.java2nb.novel.xiaoshuo.XiaoshuodbSyncProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.ServletComponentScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.net.InetAddress;

/**
 * novel-crawl 启动入口。
 *
 * @author Administrator
 */
@SpringBootApplication
@EnableCaching
@EnableScheduling
@ServletComponentScan
@EnableConfigurationProperties({XiaoshuodbSyncProperties.class, CrawlPicSaveProperties.class, NovelFileOssProperties.class})
@MapperScan(basePackages = {"com.java2nb.novel.mapper"})
@Slf4j
public class CrawlNovelApplication {

    public static void main(String[] args) {
        SpringApplication.run(CrawlNovelApplication.class);
    }

    @Bean
    public CommandLineRunner commandLineRunner(ApplicationContext ctx) {
        return args -> {
            log.info("novel-crawl started, baseUrl=http://{}:{}", InetAddress.getLocalHost().getHostAddress(),
                ctx.getEnvironment().getProperty("server.port"));
        };
    }


}
