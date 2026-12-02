package com.example.demo.services;

import com.example.demo.config.LegacyBlogAuthorBackfill;
import com.example.demo.dto.blog.BlogCreateDto;
import com.example.demo.dto.profile.ProfileUpdateDto;
import com.example.demo.model.Blog;
import com.example.demo.model.User;
import com.example.demo.repository.BlogRepository;
import com.example.demo.repository.UserRepository;
import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** "Mənim bloqlarım" must keep showing a user's posts after the user changes their email. */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class MyBlogsIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean EmailService emailService; // no SMTP in tests

    @Autowired BlogService blogService;
    @Autowired ProfileService profileService;
    @Autowired UserRepository userRepository;
    @Autowired BlogRepository blogRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mockMvc;
    @Autowired PasswordEncoder passwordEncoder;

    private static final String PASSWORD = "Secret123";
    @Autowired LegacyBlogAuthorBackfill legacyBlogAuthorBackfill;

    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final List<Long> userIds = new ArrayList<>();

    @Test
    void myBlogsPageStillListsPostsAfterEmailChange() throws Exception {
        String oldEmail = "blogger-" + run + "@example.test";
        String newEmail = "renamed-" + run + "@example.test";
        newUser(oldEmail);
        String title = "Post " + run;
        blogService.createBlog(oldEmail, blogForm(title), null);

        ProfileUpdateDto profile = new ProfileUpdateDto();
        profile.setEmail(newEmail);
        profile.setFullName("Blogger " + run);
        profile.setCurrentPassword(PASSWORD);   // required since email changes need the current password
        profileService.updateProfile(oldEmail, profile);

        assertThat(blogService.getMyBlogs(newEmail, 0, 9).getContent())
                .extracting(b -> b.getTitle()).containsExactly(title);

        String html = mockMvc.perform(get("/menim-bloqlarim").with(user(newEmail).roles("USER")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains(title);
    }

    @Test
    void legacyPostWithoutAuthorIdIsLinkedByTheStartupBackfill_andSurvivesAnEmailChange() throws Exception {
        String email = "legacy-" + run + "@example.test";
        User me = newUser(email);
        User other = newUser("other-" + run + "@example.test");

        Blog legacy = blog("Legacy " + run, email, null);                 // created before authorId existed
        Blog orphan = blog("Orphan " + run, "gone-" + run + "@example.test", null); // author no longer exists
        Blog mine = blog("Mine " + run, email, me.getId());
        blog("Not mine " + run, other.getEmail(), other.getId());

        // before the backfill the legacy post is not linked to anyone
        assertThat(blogService.getMyBlogs(email, 0, 9).getContent()).extracting(b -> b.getId())
                .containsExactly(mine.getId());

        legacyBlogAuthorBackfill.run(null);   // the same runner Spring Boot executes on startup

        assertThat(blogRepository.findById(legacy.getId()).orElseThrow().getAuthorId()).isEqualTo(me.getId());
        assertThat(blogRepository.findById(orphan.getId()).orElseThrow().getAuthorId()).isNull();
        assertThat(blogService.getMyBlogs(email, 0, 9).getContent()).extracting(b -> b.getId())
                .containsExactlyInAnyOrder(legacy.getId(), mine.getId());

        // idempotent: a second run changes nothing
        assertThat(blogRepository.assignMissingAuthorIds()).isZero();

        // after an email change the (former legacy) post is still found, and the owner can delete it
        String newEmail = "legacy-renamed-" + run + "@example.test";
        ProfileUpdateDto profile = new ProfileUpdateDto();
        profile.setEmail(newEmail);
        profile.setFullName("Legacy " + run);
        profile.setCurrentPassword(PASSWORD);   // required since email changes need the current password
        profileService.updateProfile(email, profile);

        assertThat(blogService.getMyBlogs(newEmail, 0, 9).getContent()).extracting(b -> b.getId())
                .containsExactlyInAnyOrder(legacy.getId(), mine.getId());
        blogService.deleteMyBlog(newEmail, legacy.getId());
        assertThat(blogRepository.findById(legacy.getId())).isEmpty();
    }

    private BlogCreateDto blogForm(String title) {
        BlogCreateDto dto = new BlogCreateDto();
        dto.setTitle(title);
        dto.setShortDescription("short");
        dto.setContent("content");
        dto.setTags("");
        return dto;
    }

    private Blog blog(String title, String authorEmail, Long authorId) {
        Blog b = new Blog();
        b.setTitle(title);
        b.setShortDescription("short");
        b.setContent("content");
        b.setAuthor(authorEmail);
        b.setAuthorId(authorId);
        b.setCreatedAt(LocalDate.now());
        b.setIsActive(true);
        return blogRepository.save(b);
    }

    private User newUser(String email) {
        User u = new User();
        u.setEmail(email);
        u.setFullName("IT user");
        u.setPasswordHash(passwordEncoder.encode(PASSWORD));
        u = userRepository.save(u);
        userIds.add(u.getId());
        return u;
    }

    @AfterEach
    void cleanUp() {
        if (userIds.isEmpty()) return;
        String ids = String.join(",", userIds.stream().map(String::valueOf).toList()); // numeric ids only
        jdbc.update("delete from blog_tags where blog_id in (select id from blogs where author_id in (" + ids + ") or author like ?)",
                "%" + run + "@example.test");
        jdbc.update("delete from blogs where author_id in (" + ids + ") or author like ?", "%" + run + "@example.test");
        jdbc.update("delete from users where id in (" + ids + ")");
    }
}
