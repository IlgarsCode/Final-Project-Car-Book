package com.example.demo.services;

import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The public car list must render completely for an anonymous visitor.
 * <p>
 * Runs against a real Tomcat on purpose: MockMvc never commits its response, so it cannot reproduce the bug.
 * The page is larger than the 8 KB response buffer, so Tomcat has already sent the first part (the response is
 * committed) when Thymeleaf reaches the first {@code th:action} POST form. Spring Security creates the CSRF token
 * lazily and stores it in the HTTP session; an anonymous visitor has no session yet, and one cannot be created
 * after the response is committed ("Cannot create a session after the response has been committed"), so the page
 * used to end in the middle of the first car card.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
class AnonymousCarListRenderingIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    /** Tomcat's default response buffer; output beyond it commits the response. */
    private static final int RESPONSE_BUFFER_BYTES = 8 * 1024;
    private static final String CART_FORM = "action=\"/sebet/elave-et\"";
    private static final Pattern CSRF_FIELD = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");
    private static final Pattern SESSION_COOKIE = Pattern.compile("JSESSIONID=([^;]+)");

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String run = UUID.randomUUID().toString().substring(0, 8);
    private final List<String> slugs = new ArrayList<>();

    @BeforeEach
    void someCarsWithPrices() {
        // the list only shows cars that have a category and a segment
        String group = "render-" + run;
        jdbc.update("insert into car_categories(name, slug) values (?, ?)", group, group);
        jdbc.update("insert into car_segments(name, slug) values (?, ?)", group, group);
        for (int i = 1; i <= 3; i++) {
            String slug = "render-" + i + "-" + run;
            jdbc.update("""
                    insert into cars(title, brand, slug, year, is_active, category_id, segment_id)
                    values (?, 'IT', ?, 2024, true,
                      (select id from car_categories where slug = ?), (select id from car_segments where slug = ?))""",
                    "Render car " + i + " " + run, slug, group, group);
            Long carId = jdbc.queryForObject("select id from cars where slug = ?", Long.class, slug);
            jdbc.update("""
                    insert into car_pricing(car_id,hourly_rate,daily_rate,monthly_leasing_rate,is_active,
                      hourly_discount_active,daily_discount_active,leasing_discount_active)
                    values (?,10,50,900,true,false,false,false)""", carId);
            slugs.add(slug);
        }
    }

    @AfterEach
    void cleanUp() {
        String like = "%" + run + "%";
        jdbc.update("delete from car_pricing where car_id in (select id from cars where slug like ?)", like);
        jdbc.update("delete from cars where slug like ?", like);
        jdbc.update("delete from car_categories where slug like ?", like);
        jdbc.update("delete from car_segments where slug like ?", like);
    }

    @Test
    void carListRendersCompletelyForAnAnonymousVisitor() throws Exception {
        HttpResponse<String> page;
        try {
            page = http.send(
                    HttpRequest.newBuilder(url("/avtomobiller")).header("Accept", "text/html").GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError("/avtomobiller was cut off while it was being sent", e);
        }

        assertThat(page.statusCode()).isEqualTo(200);
        String html = page.body();

        // Precondition of the scenario: the first CSRF-protected form only comes after the response was committed.
        int firstCartForm = html.indexOf(CART_FORM);
        assertThat(firstCartForm).as("booking form of the first car is rendered").isPositive();
        assertThat(html.substring(0, firstCartForm).getBytes(StandardCharsets.UTF_8).length)
                .as("the first booking form must start after the %d byte response buffer, otherwise this test "
                        + "no longer covers the committed-response case", RESPONSE_BUFFER_BYTES)
                .isGreaterThan(RESPONSE_BUFFER_BYTES);

        // The whole page arrived: every car card with its booking form, the pagination and the footer.
        assertThat(html.stripTrailing()).endsWith("</html>");
        assertThat(html).contains(slugs);
        assertThat(count(html, CART_FORM)).isEqualTo(slugs.size());

        // The token in the forms is stored in the session the visitor got with this response, so the booking
        // button works: the request passes the CSRF check and only then is sent to the login page.
        String sessionId = page.headers().allValues("Set-Cookie").stream()
                .map(SESSION_COOKIE::matcher).filter(Matcher::find).map(m -> m.group(1))
                .findFirst().orElse(null);
        assertThat(sessionId).as("session cookie for the CSRF token").isNotNull();
        Matcher csrf = CSRF_FIELD.matcher(html.substring(firstCartForm));
        assertThat(csrf.find()).as("CSRF token in the booking form").isTrue();
        String token = csrf.group(1);

        HttpResponse<String> booking = postCartForm(sessionId, token);
        assertThat(booking.statusCode()).isEqualTo(302);
        assertThat(booking.headers().firstValue("Location")).hasValueSatisfying(l -> assertThat(l).endsWith("/giris"));

        // CSRF protection is unchanged: a wrong token is still rejected before it gets that far.
        assertThat(postCartForm(sessionId, "not-the-token").statusCode()).as("wrong CSRF token").isBetween(400, 499);
    }

    private HttpResponse<String> postCartForm(String sessionId, String csrfToken) throws Exception {
        Long carId = jdbc.queryForObject("select id from cars where slug = ?", Long.class, slugs.get(0));
        String form = "_csrf=" + URLEncoder.encode(csrfToken, StandardCharsets.UTF_8) + "&carId=" + carId
                + "&rateType=DAILY&unitCount=1";
        return http.send(HttpRequest.newBuilder(url("/sebet/elave-et"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Cookie", "JSESSIONID=" + sessionId)
                        .POST(HttpRequest.BodyPublishers.ofString(form))
                        .build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private URI url(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static int count(String text, String part) {
        int n = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) n++;
        return n;
    }
}
