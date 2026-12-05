package com.example.demo.config;

import com.example.demo.controller.dashboard.DashboardController;
import com.example.demo.controller.web.HomeController;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/**
 * Makes sure the CSRF token of a page exists before the page is rendered.
 * <p>
 * Spring Security creates the token lazily, the first time a template needs it ({@code th:action} on a POST form,
 * {@code ${_csrf.token}}), and stores it in the HTTP session. An anonymous visitor has no session yet, and none can
 * be created once the response is committed, which happens as soon as a large page has filled the response buffer
 * (8 KB in Tomcat). A POST form further down such a page, e.g. the booking buttons on {@code /avtomobiller}, then
 * failed with "Cannot create a session after the response has been committed" and the page was cut off there.
 * <p>
 * Resolving the token here, before the handler runs, stores it (and creates the session) while the response is
 * still open. Only the page controllers are covered, so static resources and the JSON API stay without a session.
 * How the token is generated, masked per response and checked on POST does not change.
 */
@ControllerAdvice(basePackageClasses = {HomeController.class, DashboardController.class})
public class CsrfTokenAdvice {

    @ModelAttribute
    public void loadCsrfToken(CsrfToken csrfToken) {
        if (csrfToken != null) {
            csrfToken.getToken();
        }
    }
}
