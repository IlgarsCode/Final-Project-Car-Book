package com.example.demo.services;

import com.example.demo.support.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings.Redirects;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Access-denied handling on a real servlet container (embedded Tomcat, real PostgreSQL).
 * <p>
 * {@code CustomAccessDeniedHandler} forwards to {@code /error/403-view}. A forward keeps the HTTP method of the
 * rejected request, and MockMvc only records forwards without executing them, so whether a rejected POST really
 * ends on the 403 page (and not on 405 Method Not Allowed) can only be seen on a running server.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.jpa.show-sql=false",
        "app.upload.dir=${java.io.tmpdir}/carbook-test-uploads"
})
@EnabledIf("com.example.demo.support.PostgresTestDatabase#isAvailable")
class AccessDeniedPageServerIntegrationTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.register(registry);
    }

    private static final Pattern SESSION_COOKIE = Pattern.compile("JSESSIONID=[^;]+");
    private static final Pattern CSRF_FIELD = Pattern.compile("name=\"_csrf\"\\s+value=\"([^\"]+)\"");
    /** Heading of templates/error/403.html. */
    private static final String FORBIDDEN_PAGE_HEADING = "Bu səhifəyə giriş qadağandır";

    @MockitoBean EmailService emailService;

    @Autowired TestRestTemplate restTemplate;

    private TestRestTemplate http;

    @BeforeEach
    void client() {
        // every response is asserted exactly as the server sent it
        http = restTemplate.withRedirects(Redirects.DONT_FOLLOW);
    }

    /** A browser session whose CSRF token is stored on the server (as after opening any page with a form). */
    private record Session(String cookie, String csrfToken) {}

    private Session openSession() {
        ResponseEntity<String> page = http.getForEntity("/giris", String.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);

        String setCookie = String.join("; ", page.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE));
        Matcher cookie = SESSION_COOKIE.matcher(setCookie);
        assertThat(cookie.find()).as("session cookie in '%s'", setCookie).isTrue();

        Matcher token = CSRF_FIELD.matcher(page.getBody());
        assertThat(token.find()).as("CSRF field on the login page").isTrue();
        return new Session(cookie.group(), token.group(1));
    }

    private static HttpHeaders browserHeaders(Session session) {
        HttpHeaders headers = new HttpHeaders();
        headers.add(HttpHeaders.COOKIE, session.cookie());
        headers.setAccept(List.of(MediaType.TEXT_HTML));
        return headers;
    }

    /** The "add to cart" form as a browser submits it, with the given {@code _csrf} value. */
    private ResponseEntity<String> addToCart(Session session, String csrfToken) {
        HttpHeaders headers = browserHeaders(session);
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("carId", "1");
        form.add("_csrf", csrfToken);
        return http.exchange("/sebet/elave-et", HttpMethod.POST, new HttpEntity<>(form, headers), String.class);
    }

    private static void assertForbiddenPage(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getContentType()).isNotNull()
                .satisfies(type -> assertThat(type.isCompatibleWith(MediaType.TEXT_HTML)).isTrue());
        assertThat(response.getBody()).contains(FORBIDDEN_PAGE_HEADING);
    }

    @Test
    void postWithWrongCsrfTokenGets403Page() {
        Session session = openSession();

        assertForbiddenPage(addToCart(session, "wrong-" + session.csrfToken()));
    }

    @Test
    void sameFormWithTheRightCsrfTokenPassesTheCsrfCheck() {
        // control for the test above: with a valid token the anonymous visitor is sent to the login page instead,
        // so the 403 there comes from the CSRF check
        Session session = openSession();

        ResponseEntity<String> response = addToCart(session, session.csrfToken());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).isNotNull()
                .satisfies(location -> assertThat(location.getPath()).isEqualTo("/giris"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUT", "PATCH", "DELETE"})
    void otherStateChangingMethodsWithWrongCsrfTokenGet403Page(String method) {
        Session session = openSession();
        HttpHeaders headers = browserHeaders(session);
        headers.add("X-CSRF-TOKEN", "wrong-" + session.csrfToken());

        assertForbiddenPage(http.exchange(
                "/sebet/elave-et", HttpMethod.valueOf(method), new HttpEntity<>(headers), String.class));
    }
}
