package com.example.demo.services;

import com.example.demo.support.PostgresTestDatabase;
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
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Hard deletes with related data, and error pages for client errors. */
@SpringBootTest(properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
@AutoConfigureMockMvc
class MaintenanceIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    @MockitoBean EmailService emailService;

    @Autowired MockMvc mockMvc;
    @Autowired JdbcTemplate jdbc;

    private final String run = UUID.randomUUID().toString().substring(0, 8);

    private Long id(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    private Long newUser(String name) {
        jdbc.update("insert into users(email, password_hash, is_active) values (?, 'x', true)", name + "-" + run + "@example.test");
        return id("select id from users where email = ?", name + "-" + run + "@example.test");
    }

    private Long newCar(String name) {
        jdbc.update("insert into cars(title, slug, is_active) values (?, ?, true)", name, name + "-" + run);
        return id("select id from cars where slug = ?", name + "-" + run);
    }

    private Long newOrder(Long userId, Long carId, long no) {
        jdbc.update("""
                insert into orders(user_id, user_order_no, status, pickup_location, dropoff_location, pickup_date, dropoff_date,
                                   total_amount, rental_days, created_at)
                values (?, ?, 'PENDING', 'A', 'B', date '2060-01-01' + ?::int, date '2060-01-03' + ?::int, 10, 2, now())""",
                userId, no, (int) no * 10, (int) no * 10);
        Long orderId = id("select id from orders where user_id = ? and user_order_no = ?", userId, no);
        jdbc.update("""
                insert into order_items(order_id, car_id, car_title_snapshot, rate_type, unit_price_snapshot, unit_count_snapshot,
                                        quantity, line_total)
                values (?, ?, 'car', 'DAILY', 5, 2, 1, 10)""", orderId, carId);
        return orderId;
    }

    // ------------------------------------------------------------------ blog with comments and replies

    @Test
    void adminCanDeleteABlogThatHasCommentsAndReplies() throws Exception {
        Long blogId = blogWithCommentAndReply("Admin delete");

        mockMvc.perform(post("/dashboard/blogs/" + blogId + "/delete").with(csrf()).with(user("admin").roles("ADMIN")))
                .andExpect(status().is3xxRedirection());

        assertThat(jdbc.queryForObject("select count(*) from blogs where id = ?", Integer.class, blogId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from blog_comments where blog_id = ?", Integer.class, blogId)).isZero();
    }

    @Test
    void ownerCanDeleteTheirBlogThatHasComments() throws Exception {
        Long userId = newUser("blogger");
        Long blogId = blogWithCommentAndReply("Owner delete");
        jdbc.update("update blogs set author_id = ? where id = ?", userId, blogId);

        mockMvc.perform(post("/menim-bloqlarim/" + blogId + "/sil").with(csrf())
                        .with(user("blogger-" + run + "@example.test").roles("USER")))
                .andExpect(redirectedUrl("/menim-bloqlarim?deleted=1"));

        assertThat(jdbc.queryForObject("select count(*) from blogs where id = ?", Integer.class, blogId)).isZero();
    }

    private Long blogWithCommentAndReply(String title) {
        jdbc.update("insert into blogs(title, author, is_active, created_at) values (?, 'x', true, current_date)", title + " " + run);
        Long blogId = id("select id from blogs where title = ?", title + " " + run);
        jdbc.update("insert into blog_comments(blog_id, full_name, email, message, created_at, is_active) values (?, 'A', 'a@x', 'root', now(), true)", blogId);
        Long rootId = id("select id from blog_comments where blog_id = ? and message = 'root'", blogId);
        jdbc.update("insert into blog_comments(blog_id, parent_id, full_name, email, message, created_at, is_active) values (?, ?, 'B', 'b@x', 'reply', now(), true)", blogId, rootId);
        return blogId;
    }

    // ------------------------------------------------------------------ car hard delete

    @Test
    void carUsedInOrdersIsNotDeletedAndTheAdminSeesWhy() throws Exception {
        Long carId = newCar("used-car");
        newOrder(newUser("renter"), carId, 1);

        mockMvc.perform(post("/dashboard/cars/hard-delete/" + carId).with(csrf()).with(user("admin").roles("ADMIN")))
                .andExpect(redirectedUrl("/dashboard/cars"))
                .andExpect(flash().attribute("deleteError", containsString("deaktiv edin")));
        assertThat(jdbc.queryForObject("select count(*) from cars where id = ?", Integer.class, carId)).isEqualTo(1);
    }

    @Test
    void carWithPricingReviewsAndCartItemsCanBeDeleted() throws Exception {
        Long carId = newCar("free-car");
        jdbc.update("insert into car_pricing(car_id,hourly_rate,daily_rate,monthly_leasing_rate,is_active,hourly_discount_active,daily_discount_active,leasing_discount_active) values (?,1,1,1,true,false,false,false)", carId);
        jdbc.update("insert into car_reviews(car_id, full_name, message, rating, is_active, created_at) values (?, 'R', 'ok', 5, true, now())", carId);
        Long userId = newUser("shopper");
        jdbc.update("insert into carts(user_id, created_at, updated_at) values (?, now(), now())", userId);
        jdbc.update("insert into cart_items(cart_id, car_id, rate_type, unit_price_snapshot, unit_count, quantity) select id, ?, 'DAILY', 1, 1, 1 from carts where user_id = ?", carId, userId);

        mockMvc.perform(post("/dashboard/cars/hard-delete/" + carId).with(csrf()).with(user("admin").roles("ADMIN")))
                .andExpect(redirectedUrl("/dashboard/cars"))
                .andExpect(flash().attributeCount(0));
        assertThat(jdbc.queryForObject("select count(*) from cars where id = ?", Integer.class, carId)).isZero();
    }

    // ------------------------------------------------------------------ order hard delete

    @Test
    void orderWithASuccessfulPaymentIsKept() throws Exception {
        Long orderId = newOrder(newUser("payer"), newCar("paid-car"), 1);
        jdbc.update("insert into payments(order_id, provider, amount, currency, status, intent_id, created_at) values (?, 'FAKE', 10, 'USD', 'SUCCEEDED', ?, now())", orderId, "pi_" + run);

        mockMvc.perform(post("/dashboard/orders/" + orderId + "/delete").with(csrf()).with(user("admin").roles("ADMIN")))
                .andExpect(redirectedUrl("/dashboard/orders"))
                .andExpect(flash().attribute("deleteError", containsString("CANCELED")));
        assertThat(jdbc.queryForObject("select count(*) from orders where id = ?", Integer.class, orderId)).isEqualTo(1);
    }

    @Test
    void orderWithOnlyFailedPaymentAttemptsCanBeDeleted() throws Exception {
        Long orderId = newOrder(newUser("failer"), newCar("failed-car"), 1);
        jdbc.update("insert into payments(order_id, provider, amount, currency, status, intent_id, created_at) values (?, 'FAKE', 10, 'USD', 'FAILED', ?, now())", orderId, "pi_f_" + run);

        mockMvc.perform(post("/dashboard/orders/" + orderId + "/delete").with(csrf()).with(user("admin").roles("ADMIN")))
                .andExpect(redirectedUrl("/dashboard/orders"))
                .andExpect(flash().attributeCount(0));
        assertThat(jdbc.queryForObject("select count(*) from orders where id = ?", Integer.class, orderId)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from payments where order_id = ?", Integer.class, orderId)).isZero();
    }

    // ------------------------------------------------------------------ error pages

    @Test
    void clientErrorsShowTheMatchingPageInsteadOf500() throws Exception {
        mockMvc.perform(get("/dashboard").with(user("user@example.test").roles("USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/error/403-view")).andExpect(content().string(containsString("403")));

        // 400: wrong parameter type -> 4xx page with the real status, not the 500 page
        mockMvc.perform(get("/error").requestAttr("jakarta.servlet.error.status_code", 400))
                .andExpect(content().string(containsString("Sorğu yerinə yetirilmədi")))
                .andExpect(content().string(containsString(">400<")));
        mockMvc.perform(get("/error").requestAttr("jakarta.servlet.error.status_code", 429))
                .andExpect(content().string(containsString("Çox sayda sorğu")));
        mockMvc.perform(get("/error").requestAttr("jakarta.servlet.error.status_code", 500))
                .andExpect(content().string(containsString("500")));
    }

    @AfterEach
    void cleanUp() {
        String like = "%" + run + "%";
        jdbc.update("delete from payments where order_id in (select o.id from orders o join users u on u.id = o.user_id where u.email like ?)", like);
        jdbc.update("delete from order_items where order_id in (select o.id from orders o join users u on u.id = o.user_id where u.email like ?)", like);
        jdbc.update("delete from orders where user_id in (select id from users where email like ?)", like);
        jdbc.update("delete from cart_items where cart_id in (select c.id from carts c join users u on u.id = c.user_id where u.email like ?)", like);
        jdbc.update("delete from carts where user_id in (select id from users where email like ?)", like);
        jdbc.update("delete from car_reviews where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from car_pricing where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from cars where slug like ?", like);
        jdbc.update("delete from blog_comments where blog_id in (select id from blogs where title like ?)", like);
        jdbc.update("delete from blogs where title like ?", like);
        jdbc.update("delete from users where email like ?", like);
    }
}
