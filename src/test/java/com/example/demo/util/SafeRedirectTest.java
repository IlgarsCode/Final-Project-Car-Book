package com.example.demo.util;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class SafeRedirectTest {

    @ParameterizedTest
    @ValueSource(strings = {"/dashboard/blogs", "/dashboard/blogs?page=2&q=x"})
    void inAppPathsAreKept(String target) {
        assertThat(SafeRedirect.localPathOr(target, "/fallback")).isEqualTo(target);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"https://evil.example", "//evil.example/x", "/\\evil.example", "evil.example",
            "javascript:alert(1)", "/ok\r\nSet-Cookie: x=1"})
    void externalOrMalformedTargetsFallBack(String target) {
        assertThat(SafeRedirect.localPathOr(target, "/fallback")).isEqualTo("/fallback");
    }

    @ParameterizedTest
    @CsvSource({
            "http://localhost:8080/avtomobiller/bmw?rate=DAILY, /avtomobiller/bmw?rate=DAILY",
            "https://evil.example/phish?x=1, /phish?x=1",       // never leaves this application
            "https://evil.example, /sebet",
            "not a uri, /sebet"
    })
    void refererKeepsOnlyThePath(String referer, String expected) {
        assertThat(SafeRedirect.pathOfReferer(referer, "/sebet")).isEqualTo(expected);
    }
}
