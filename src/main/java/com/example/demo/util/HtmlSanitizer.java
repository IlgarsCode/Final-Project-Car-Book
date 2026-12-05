package com.example.demo.util;

import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

/**
 * Cleans admin-entered HTML before it is rendered unescaped: keeps simple formatting (b, i, em, strong, br, p,
 * lists, blockquote, http(s) links) and removes scripts, event handlers, javascript: URLs, iframes, styles etc.
 * Used from templates as ${@htmlSanitizer.basic(...)}.
 */
@Component("htmlSanitizer")
public class HtmlSanitizer {

    public String basic(String html) {
        if (html == null || html.isBlank()) return "";
        return Jsoup.clean(html, Safelist.basic());
    }
}
