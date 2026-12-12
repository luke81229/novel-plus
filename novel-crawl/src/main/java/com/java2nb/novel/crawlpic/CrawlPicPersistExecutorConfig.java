package com.java2nb.novel.crawlpic;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * {@code pic.save.type=2} 时启用，供封面异步落库与主事务解耦。
 */
@Configuration
@ConditionalOnProperty(prefix = "pic.save", name = "type", havingValue = "2")
public class CrawlPicPersistExecutorConfig {

    @Bean(name = "crawlBookPicPersistExecutor")
    public ThreadPoolTaskExecutor crawlBookPicPersistExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("crawl-book-pic-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(500);
        executor.initialize();
        return executor;
    }
}
