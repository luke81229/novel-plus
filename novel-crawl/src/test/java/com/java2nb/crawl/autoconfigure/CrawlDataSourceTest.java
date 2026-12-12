package com.java2nb.crawl.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.*;

class CrawlDataSourceTest {

    @Test
    void configuredDataSourceDoesNotWrapDriverInAnotherPool() {
        var yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        String type = yaml.getObject().getProperty("spring.datasource.type");
        assertEquals(DriverManagerDataSource.class.getName(), type);
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
            .withPropertyValues("spring.datasource.type=" + type,
                "spring.datasource.url=jdbc:h2:mem:driverfactory", "spring.datasource.driver-class-name=org.h2.Driver")
            .run(context -> {
                assertNull(context.getStartupFailure());
                assertInstanceOf(DriverManagerDataSource.class, context.getBean(DataSource.class));
                try (var connection = context.getBean(DataSource.class).getConnection()) {
                    assertTrue(connection.isValid(1));
                }
            });
    }
}
