package com.example.demo.services;

import com.example.demo.model.Banner;
import com.example.demo.repository.BannerRepository;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Missing images (banner without photo, car/blog/about without image) must never render "url(null)" / "url('')"
 * or src="null": the browser would request /null (a broken image and, before the request-cache fix, a bad
 * post-login target). Every such place has to fall back to a bundled default image.
 */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class PublicPagesImageFallbackIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    private static final Pattern BROKEN_URL =
            Pattern.compile("url\\(\\s*['\"]?\\s*(null)?\\s*['\"]?\\s*\\)|src=\"null\"|src=\"\"");

    @MockitoBean BannerRepository bannerRepository;
    @MockitoBean EmailService emailService;

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private Long carId;
    private Long blogId;

    @BeforeEach
    void dataWithoutImages() {
        Banner withoutPhoto = new Banner();
        withoutPhoto.setTitle("No photo");
        withoutPhoto.setActive(true);
        when(bannerRepository.findFirstByBannerTypeAndIsActiveTrueOrderByIdDesc(any()))
                .thenReturn(Optional.of(withoutPhoto));

        jdbc.update("insert into cars(title, brand, slug, is_active, image_url) values (?, 'IT', ?, true, null)",
                "No image car " + run, "no-image-" + run);
        carId = jdbc.queryForObject("select id from cars where slug = ?", Long.class, "no-image-" + run);
        jdbc.update("""
                insert into blogs(title, short_description, content, author, is_active, created_at, image_url)
                values (?, 'short', 'content', ?, true, current_date + 1, null)""",
                "No image blog " + run, "nobody-" + run + "@example.test");
        blogId = jdbc.queryForObject("select id from blogs where title = ?", Long.class, "No image blog " + run);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from blogs where id = ?", blogId);
        jdbc.update("delete from cars where id = ?", carId);
    }

    @Test
    void noPageRendersAnEmptyOrNullImageUrl() throws Exception {
        List<MockHttpServletRequestBuilder> pages = List.of(
                get("/"), get("/haqqimizda"), get("/xidmetler"), get("/elaqe"), get("/qiymetler"),
                get("/avtomobiller"), get("/avtomobiller/no-image-" + run), get("/bloq"), get("/bloq/" + blogId),
                get("/reyler"), get("/bloq/yeni").with(user("someone@example.test").roles("USER")));

        for (MockHttpServletRequestBuilder page : pages) {
            var result = mockMvc.perform(page).andExpect(status().isOk()).andReturn();
            String path = result.getRequest().getRequestURI();
            String html = result.getResponse().getContentAsString();
            var broken = BROKEN_URL.matcher(html);
            boolean found = broken.find();
            assertThat(found).as("%s contains a broken image url: %s", path, found ? broken.group() : "").isFalse();
            assertThat(html).as(path).contains("/images/bg_1.jpg");   // banner without photo -> default
        }

        String home = mockMvc.perform(get("/")).andReturn().getResponse().getContentAsString();
        assertThat(home).contains("/images/car-1.jpg");    // car without image
        assertThat(home).contains("/images/image_1.jpg");  // blog without image
        assertThat(mockMvc.perform(get("/haqqimizda")).andReturn().getResponse().getContentAsString())
                .contains("/images/about.jpg");            // about without image
        String blogPage = mockMvc.perform(get("/bloq/" + blogId)).andReturn().getResponse().getContentAsString();
        assertThat(blogPage).doesNotContain("class=\"img-fluid blog-detail-image\"");  // no image -> block hidden
    }
}
