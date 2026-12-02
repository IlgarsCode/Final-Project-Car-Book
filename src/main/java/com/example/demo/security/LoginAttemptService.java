package com.example.demo.security;

import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Brute-force protection for the login form: too many failed logins for one email (or from one IP)
 * within {@link #WINDOW} block further attempts for that email / IP until the window has passed.
 */
@Service
@RequiredArgsConstructor
public class LoginAttemptService {

    static final Duration WINDOW = Duration.ofMinutes(15);
    static final int MAX_FAILURES_PER_EMAIL = 5;
    static final int MAX_FAILURES_PER_IP = 20;

    private final RateLimiter rateLimiter;

    public boolean isBlocked(String email, String ip) {
        return rateLimiter.recentCount(emailKey(email), WINDOW) >= MAX_FAILURES_PER_EMAIL
                || rateLimiter.recentCount(ipKey(ip), WINDOW) >= MAX_FAILURES_PER_IP;
    }

    @EventListener
    public void onFailure(AuthenticationFailureBadCredentialsEvent event) {
        rateLimiter.record(emailKey(String.valueOf(event.getAuthentication().getPrincipal())));
        rateLimiter.record(ipKey(ipOf(event.getAuthentication().getDetails())));
    }

    @EventListener
    public void onSuccess(AuthenticationSuccessEvent event) {
        rateLimiter.reset(emailKey(event.getAuthentication().getName()));
    }

    private static String ipOf(Object details) {
        return (details instanceof WebAuthenticationDetails web) ? web.getRemoteAddress() : ClientIp.current();
    }

    private static String emailKey(String email) {
        return "login-fail:email:" + (email == null ? "" : email.trim().toLowerCase());
    }

    private static String ipKey(String ip) {
        return "login-fail:ip:" + ip;
    }
}
