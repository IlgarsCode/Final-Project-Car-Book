package com.example.demo;

import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(properties = "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads")
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
class CarbookApplicationTests {

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) {
		PostgresTestDatabase.register(registry);
	}

	@Test
	void contextLoads() {
	}

}
