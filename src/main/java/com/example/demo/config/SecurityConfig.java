package com.example.demo.config;

import com.example.demo.security.CustomUserDetailsService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.security.servlet.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.http.MediaType;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.util.matcher.AndRequestMatcher;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;

import java.util.Map;
import java.util.Set;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.web.authentication.ExceptionMappingAuthenticationFailureHandler;

@Configuration
@RequiredArgsConstructor
@EnableMethodSecurity
public class SecurityConfig {

    private final CustomUserDetailsService customUserDetailsService;
    private final CustomAccessDeniedHandler accessDeniedHandler;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(customUserDetailsService);
        provider.setPasswordEncoder(encoder);
        return provider;
    }

    // SUPER_ADMIN > ADMIN > USER
    @Bean
    public RoleHierarchy roleHierarchy() {
        RoleHierarchyImpl hierarchy = new RoleHierarchyImpl();
        hierarchy.setHierarchy("""
            ROLE_SUPER_ADMIN > ROLE_ADMIN
            ROLE_ADMIN > ROLE_USER
        """);
        return hierarchy;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {

        http
                // CSRF protection is ON (Spring Security default). Every POST form uses th:action, which adds
                // the token automatically; logout is POST /cixis. CsrfTokenAdvice creates the token before a page
                // is rendered, so that large pages can still store it in a new session.

                .authenticationProvider(authenticationProvider(passwordEncoder()))

                .authorizeHttpRequests(auth -> auth

                        // STATIC
                        .requestMatchers(PathRequest.toStaticResources().atCommonLocations()).permitAll()
                        .requestMatchers(
                                "/fonts/**",
                                "/css/**", "/js/**",
                                "/images/**", "/img/**",
                                "/scss/**", "/lib/**", "/plugins/**",
                                "/webjars/**",
                                "/uploads/**"
                        ).permitAll()

                        //  Error page-lər
                        .requestMatchers("/error", "/error/**").permitAll()

                        // AUTH (AZ route-lar)
                        .requestMatchers(
                                "/giris",
                                "/qeydiyyat",
                                "/qeydiyyat-tesdiq",
                                "/sifreni-unutdum",
                                "/otp-tesdiq",
                                "/sifre-yenile"
                        ).permitAll()

                        // Public pages (AZ route-lar)
                        .requestMatchers(
                                "/", "/index",
                                "/haqqimizda",
                                "/xidmetler",
                                "/elaqe",
                                "/qiymetler", "/qiymetler/**",
                                "/avtomobiller", "/avtomobiller/**",
                                "/avtomobil", "/avtomobil/**",
                                "/bloq", "/bloq/**",
                                "/reyler"
                        ).permitAll()

                        // SUPER ADMIN
                        .requestMatchers("/dashboard/users/**").hasRole("SUPER_ADMIN")

                        // ADMIN PANEL
                        .requestMatchers("/dashboard/**").hasRole("ADMIN")

                        // USER pages (AZ route-lar)
                        .requestMatchers(
                                "/bloq/yeni",
                                "/menim-bloqlarim",
                                "/menim-bloqlarim/**",
                                "/bloq/*/serh",
                                "/bloq/*/cavab",
                                "/profil/**",

                                "/sebet/**",
                                "/rezerv/**",
                                "/sifaris",           // checkout page route
                                "/payment/**",        // hələ /payment saxlamısan, istəsən /odenis edək (aşağıda izah var)
                                "/sifarislerim/**"    // order controller səndə /sifarislerim idi
                        ).hasRole("USER")

                        .anyRequest().authenticated()
                )

                // LOGIN: /giris
                .formLogin(form -> form
                        .loginPage("/giris")
                        .loginProcessingUrl("/giris")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        // false: after login go back to the page the user originally asked for
                        // (e.g. an order link from an email); "/" only when there is no saved request.
                        .defaultSuccessUrl("/", false)
                        // locked (too many failed attempts) -> own message; everything else -> generic error
                        .failureHandler(loginFailureHandler())
                        .permitAll()
                )

                // Post-login target: remember only real page navigations (GET + Accept: text/html).
                // Otherwise a background request (e.g. an image with a missing URL -> GET /null, or a fetch)
                // could become the page the user lands on after logging in.
                .requestCache(cache -> cache.requestCache(htmlPageRequestCache()))

                // 403 handling
                .exceptionHandling(ex -> ex
                        .accessDeniedHandler(accessDeniedHandler)
                )

                // LOGOUT: /cixis
                .logout(logout -> logout
                        .logoutUrl("/cixis")
                        .logoutSuccessUrl("/giris?cixis=1")
                        .permitAll()
                );

        return http.build();
    }

    private static ExceptionMappingAuthenticationFailureHandler loginFailureHandler() {
        ExceptionMappingAuthenticationFailureHandler handler = new ExceptionMappingAuthenticationFailureHandler();
        handler.setDefaultFailureUrl("/giris?xeta=1");
        handler.setExceptionMappings(Map.of(LockedException.class.getName(), "/giris?kilid=1"));
        return handler;
    }

    private static HttpSessionRequestCache htmlPageRequestCache() {
        MediaTypeRequestMatcher htmlPage = new MediaTypeRequestMatcher(MediaType.TEXT_HTML);
        htmlPage.setIgnoredMediaTypes(Set.of(MediaType.ALL));   // "*/*" alone (fetch, images) does not count
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setRequestMatcher(new AndRequestMatcher(
                request -> "GET".equals(request.getMethod()),
                htmlPage));
        return requestCache;
    }
}