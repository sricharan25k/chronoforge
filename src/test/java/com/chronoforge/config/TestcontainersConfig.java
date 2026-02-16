package com.chronoforge.config;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared Testcontainers config.
 *
 * @ServiceConnection autoconfigures DataSource from the container.
 * Static container is reused across all test classes via Spring context caching
 * — starts once per suite, not once per class.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    @Bean
    @ServiceConnection
    public PostgreSQLContainer<?> postgresContainer() {
        return new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                .withDatabaseName("chronoforge_test")
                .withUsername("chronoforge")
                .withPassword("chronoforge")
                .withReuse(true);
    }
}
