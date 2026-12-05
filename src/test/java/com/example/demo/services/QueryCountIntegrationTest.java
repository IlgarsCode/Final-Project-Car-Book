package com.example.demo.services;

import com.example.demo.repository.BannerRepository;
import com.example.demo.support.PostgresTestDatabase;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * N+1 regression guard: the number of SQL statements of list pages must not grow with the number of rows.
 * (Counts Hibernate statements via Hibernate statistics.)
 */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=WARN",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class QueryCountIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean EmailService emailService;
    @MockitoBean BannerRepository bannerRepository;   // keep banner lookups out of the count

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManagerFactory emf;

    private final String run = UUID.randomUUID().toString().substring(0, 8);

    private long statementsFor(String path) throws Exception {
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        mockMvc.perform(get(path)).andExpect(status().isOk());
        return stats.getPrepareStatementCount();
    }

    private void addCarsWithPricingAndReviews(int n, String category) {
        for (int i = 0; i < n; i++) {
            String slug = "qc-" + run + "-" + category + "-" + i;
            jdbc.update("insert into cars(title, slug, is_active, category_id) values ('QC', ?, true, (select id from car_categories where slug = ?))",
                    slug, category);
            Long carId = jdbc.queryForObject("select id from cars where slug = ?", Long.class, slug);
            jdbc.update("insert into car_pricing(car_id,hourly_rate,daily_rate,monthly_leasing_rate,is_active,hourly_discount_active,daily_discount_active,leasing_discount_active) values (?,1,2,3,true,false,false,false)", carId);
            for (int r = 1; r <= 3; r++) {
                jdbc.update("insert into car_reviews(car_id, full_name, message, rating, is_active, created_at) values (?, 'R', 'm', ?, true, now())", carId, r + 2);
            }
        }
    }

    @Test
    void pricingPageStatementCountDoesNotDependOnTheNumberOfCars() throws Exception {
        String small = "qc-small-" + run, big = "qc-big-" + run;
        jdbc.update("insert into car_categories(name, slug) values (?, ?), (?, ?)", small, small, big, big);
        addCarsWithPricingAndReviews(2, small);
        addCarsWithPricingAndReviews(8, big);

        long withTwo = statementsFor("/qiymetler?category=" + small);
        long withEight = statementsFor("/qiymetler?category=" + big);

        assertThat(withEight).as("statements for 2 cars = %d, for 8 cars = %d", withTwo, withEight).isEqualTo(withTwo);
    }

    @Test
    void blogListStatementCountDoesNotDependOnTheNumberOfBlogs() throws Exception {
        String tagA = "qca" + run, tagB = "qcb" + run;
        jdbc.update("insert into tags(slug, name, is_active) values (?, ?, true), (?, ?, true)", tagA, tagA, tagB, tagB);
        addBlogs(1, tagA);
        addBlogs(6, tagB);

        long withOne = statementsFor("/bloq?tag=" + tagA);
        long withSix = statementsFor("/bloq?tag=" + tagB);

        assertThat(withSix).as("statements for 1 blog = %d, for 6 blogs = %d", withOne, withSix).isEqualTo(withOne);
    }

    private void addBlogs(int n, String tag) {
        for (int i = 0; i < n; i++) {
            String title = "QC blog " + run + " " + tag + " " + i;
            // a different (legacy, email-only) author per blog: author lookups must not be one query per blog
            jdbc.update("insert into blogs(title, author, author_id, is_active, created_at) values (?, ?, null, true, current_date)",
                    title, "qc-author-" + run + "-" + tag + "-" + i + "@example.test");
            Long blogId = jdbc.queryForObject("select id from blogs where title = ?", Long.class, title);
            jdbc.update("insert into blog_tags(blog_id, tag_id) select ?, id from tags where slug = ?", blogId, tag);
            jdbc.update("insert into blog_comments(blog_id, full_name, email, message, created_at, is_active) values (?, 'A', 'a@x', 'c', now(), true)", blogId);
        }
    }

    @Test
    void carPageStatementCountDoesNotDependOnTheNumberOfReviews() throws Exception {
        String cat = "qc-one-" + run;
        jdbc.update("insert into car_categories(name, slug) values (?, ?)", cat, cat);
        addCarsWithPricingAndReviews(1, cat);
        String slug = "qc-" + run + "-" + cat + "-0";
        Long carId = jdbc.queryForObject("select id from cars where slug = ?", Long.class, slug);
        addReviews(carId, 7);    // 10 reviews: more than one page (5), so the page count query runs in both cases
        long withTen = statementsFor("/avtomobiller/" + slug);
        addReviews(carId, 30);   // 40 reviews
        long withForty = statementsFor("/avtomobiller/" + slug);

        assertThat(withForty).as("statements for 10 reviews = %d, for 40 reviews = %d", withTen, withForty).isEqualTo(withTen);
    }

    private void addReviews(Long carId, int n) {
        for (int i = 0; i < n; i++) {
            jdbc.update("insert into car_reviews(car_id, full_name, message, rating, is_active, created_at) values (?, 'R', 'm', 4, true, now())", carId);
        }
    }

    @AfterEach
    void cleanUp() {
        String like = "%" + run + "%";
        jdbc.update("delete from car_reviews where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from car_pricing where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from cars where slug like ?", like);
        jdbc.update("delete from car_categories where slug like ?", like);
        jdbc.update("delete from blog_comments where blog_id in (select id from blogs where title like ?)", like);
        jdbc.update("delete from blog_tags where blog_id in (select id from blogs where title like ?)", like);
        jdbc.update("delete from blogs where title like ?", like);
        jdbc.update("delete from tags where slug like ?", like);
    }
}
