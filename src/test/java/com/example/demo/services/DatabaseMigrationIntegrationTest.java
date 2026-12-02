package com.example.demo.services;

import com.example.demo.config.SuperAdminBootstrap;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Flyway migrations are applied (schema validated by Hibernate) and roles / the first super admin are seeded. */
@SpringBootTest(properties = {"spring.jpa.show-sql=false", "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
class DatabaseMigrationIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean EmailService emailService;
    @Autowired JdbcTemplate jdbc;
    @Autowired SuperAdminBootstrap bootstrap;

    private final String email = "boss-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";

    @Test
    void migrationsAreAppliedAndRolesAreSeeded() {
        assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                .isGreaterThanOrEqualTo(2);   // V1 (or baseline) + V2
        assertThat(jdbc.queryForList("select name from roles", String.class))
                .contains("ROLE_USER", "ROLE_ADMIN", "ROLE_SUPER_ADMIN");
    }

    @Test
    void configuredAccountBecomesSuperAdminAndRerunIsHarmless() throws Exception {
        jdbc.update("insert into users(email, password_hash, is_active) values (?, 'x', true)", email);
        ReflectionTestUtils.setField((Object) AopTestUtils.getUltimateTargetObject(bootstrap), "superAdminEmail", email);

        bootstrap.run(null);
        bootstrap.run(null);   // idempotent

        assertThat(jdbc.queryForList("""
                select r.name from user_roles ur join roles r on r.id = ur.role_id
                join users u on u.id = ur.user_id where u.email = ?""", String.class, email))
                .containsExactlyInAnyOrder("ROLE_USER", "ROLE_ADMIN", "ROLE_SUPER_ADMIN");
    }

    @AfterEach
    void cleanUp() {
        ReflectionTestUtils.setField((Object) AopTestUtils.getUltimateTargetObject(bootstrap), "superAdminEmail", "");
        jdbc.update("delete from user_roles where user_id in (select id from users where email = ?)", email);
        jdbc.update("delete from users where email = ?", email);
    }
}
