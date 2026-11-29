package edu.auk.admissions.integration;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Checks the base URLs of the other modules at startup, and shortens upstream text for messages and logs. */
final class ServiceUrls {

    /** Longest upstream detail (error body, SIS reply) put into a message or a log line. */
    static final int MAX_DETAIL = 150;

    private ServiceUrls() {
    }

    /**
     * The base URL without trailing slashes; empty stays empty. Anything else must be an absolute http or
     * https URL with a host, otherwise the module does not start (a clear message instead of a 500 later).
     */
    static String checked(String property, String value) {
        String url = value == null ? "" : value.strip().replaceAll("/+$", "");
        if (url.isEmpty()) {
            return url;
        }
        String problem = property + " must be an absolute http or https URL with a host, for example http://127.0.0.1:8000.";
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(problem);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalStateException(problem);
        }
        return url;
    }

    /** A short description of a failed call: its message, or its type when it has none (a refused connection). */
    static String describe(Exception e) {
        String message = shorten(e.getMessage());
        return message.isEmpty() ? e.getClass().getSimpleName() : message;
    }

    /** One line of at most {@link #MAX_DETAIL} characters: line breaks and other control characters become spaces. */
    static String shorten(String text) {
        if (text == null) {
            return "";
        }
        String line = text.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        return line.length() <= MAX_DETAIL ? line : line.substring(0, MAX_DETAIL) + "...";
    }
}
