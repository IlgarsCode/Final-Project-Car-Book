package com.example.demo.support;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Provides a real PostgreSQL database for integration tests.
 * <ul>
 *   <li>If {@code CARBOOK_IT_DB_URL} is set, that database is used
 *       (with {@code CARBOOK_IT_DB_USERNAME} / {@code CARBOOK_IT_DB_PASSWORD}). Use a disposable database.</li>
 *   <li>Otherwise a Testcontainers PostgreSQL container is started (requires Docker).</li>
 * </ul>
 * Tests using it are skipped when neither is available.
 */
public final class PostgresTestDatabase {

    private static final String EXTERNAL_URL = System.getenv("CARBOOK_IT_DB_URL");
    private static PostgreSQLContainer<?> container;

    private PostgresTestDatabase() {}

    public static boolean isAvailable() {
        if (EXTERNAL_URL != null && !EXTERNAL_URL.isBlank()) return true;
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable t) {
            return false;
        }
    }

    public static synchronized void register(DynamicPropertyRegistry registry) {
        if (EXTERNAL_URL != null && !EXTERNAL_URL.isBlank()) {
            registry.add("spring.datasource.url", () -> EXTERNAL_URL);
            registry.add("spring.datasource.username", () -> System.getenv("CARBOOK_IT_DB_USERNAME"));
            registry.add("spring.datasource.password", () -> System.getenv("CARBOOK_IT_DB_PASSWORD"));
            return;
        }
        if (container == null) {
            container = new PostgreSQLContainer<>("postgres:16-alpine");
            container.start();
        }
        registry.add("spring.datasource.url", container::getJdbcUrl);
        registry.add("spring.datasource.username", container::getUsername);
        registry.add("spring.datasource.password", container::getPassword);
    }
}
