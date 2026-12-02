package com.example.demo.services;

import com.example.demo.repository.BannerRepository;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;

/** With no banner configured at all (fresh database), every page that shows a banner must still render. */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class PublicPagesWithoutBannerIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean BannerRepository bannerRepository; // returns Optional.empty() for every lookup -> "no banners"
    @MockitoBean EmailService emailService;

    @Autowired MockMvc mockMvc;

    @ParameterizedTest
    @ValueSource(strings = {"/", "/haqqimizda", "/xidmetler", "/elaqe", "/qiymetler", "/avtomobiller", "/bloq", "/reyler"})
    void publicPageRendersWithFallbackBanner(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/images/bg_1.jpg")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/bloq/yeni"})
    void loggedInPageRendersWithFallbackBanner(String path) throws Exception {
        mockMvc.perform(get(path).with(user("someone@example.test").roles("USER")))
                .andExpect(status().isOk());
    }
}
