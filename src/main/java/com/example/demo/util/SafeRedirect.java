package com.example.demo.util;

import java.net.URI;

/** Prevents open redirects: redirect targets taken from the request may only point inside this application. */
public final class SafeRedirect {
    private SafeRedirect() {}

    /** Returns {@code target} if it is an in-app path such as "/dashboard/blogs?page=2", otherwise {@code fallback}. */
    public static String localPathOr(String target, String fallback) {
        if (target == null || target.isBlank()) return fallback;
        String t = target.trim();
        boolean local = t.startsWith("/")
                && !t.startsWith("//")
                && !t.startsWith("/\\")
                && t.chars().noneMatch(c -> c == '\r' || c == '\n' || c == '\t');
        return local ? t : fallback;
    }

    /** Keeps only the path and query of a Referer header, so the redirect never leaves this application. */
    public static String pathOfReferer(String referer, String fallback) {
        if (referer == null || referer.isBlank()) return fallback;
        try {
            URI uri = URI.create(referer.trim());
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) return fallback;
            String query = uri.getRawQuery();
            return localPathOr(query == null ? path : path + "?" + query, fallback);
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
