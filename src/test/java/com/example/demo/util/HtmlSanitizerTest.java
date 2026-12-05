package com.example.demo.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HtmlSanitizerTest {

    private final HtmlSanitizer sanitizer = new HtmlSanitizer();

    @Test
    void removesScriptsEventHandlersAndJavascriptLinks() {
        String out = sanitizer.basic("<b>Salam</b><script>alert(1)</script>"
                + "<img src=x onerror=alert(2)><a href=\"javascript:alert(3)\">x</a><iframe src=\"//evil\"></iframe>");
        assertThat(out).contains("<b>Salam</b>")
                .doesNotContain("<script").doesNotContain("alert(1)")
                .doesNotContain("onerror").doesNotContain("javascript:").doesNotContain("<iframe");
    }

    @Test
    void keepsSimpleFormattingAndPlainText() {
        assertThat(sanitizer.basic("Bir<br>iki <i>üç</i>")).contains("<br>").contains("<i>üç</i>");
        assertThat(sanitizer.basic(null)).isEmpty();
    }
}
