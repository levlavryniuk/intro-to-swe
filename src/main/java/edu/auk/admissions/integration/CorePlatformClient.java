package edu.auk.admissions.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Calls the Core Platform (Team 2) with this module's key in the X-Module-Key header.
 * The contract is Team 2's BACKEND_DESIGN.md, section "Integration configuration and boundary".
 *
 * <p>Set app.core.url (for example http://127.0.0.1:8000) and app.core.module-key (the value Team 2
 * configures as ADMISSIONS_MODULE_KEY). When either is empty the module works on its own:
 * local sign-in, and mail through {@link MailGateway}.
 */
@Component
public class CorePlatformClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    /** Longer tickets and tokens are refused before calling the Core Platform. */
    public static final int MAX_TOKEN_LENGTH = 4096;

    private final String baseUrl;
    private final String moduleKey;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public CorePlatformClient(@Value("${app.core.url:}") String baseUrl,
                              @Value("${app.core.module-key:}") String moduleKey,
                              ObjectMapper json) {
        this.baseUrl = ServiceUrls.checked("app.core.url", baseUrl);
        this.moduleKey = moduleKey.strip();
        this.json = json;
    }

    public boolean isConnected() {
        return !baseUrl.isEmpty() && !moduleKey.isEmpty();
    }

    /** POST /api/v1/auth/module-exchange: swaps a one-use sign-in ticket for a token bound to Admissions. */
    public String exchangeTicket(String ticket) {
        JsonNode reply = post("/api/v1/auth/module-exchange", Map.of("ticket", ticket), 200);
        String token = reply.path("access_token").asText("");
        if (token.isEmpty()) {
            throw new CorePlatformException("The Core Platform did not return a token.");
        }
        return token;
    }

    /**
     * POST /api/v1/auth/introspect: who the token belongs to. Empty when the token is expired, revoked
     * or the person may not use Admissions (the Core Platform answers {"active": false}).
     * An active reply without a positive numeric user id ("sub") is not trusted: it throws
     * {@link CorePlatformException}, so two such people can never share one local account.
     */
    public Optional<CoreIdentity> introspect(String token) {
        JsonNode reply = post("/api/v1/auth/introspect", Map.of("token", token), 200);
        if (!reply.path("active").asBoolean(false)) {
            return Optional.empty();
        }
        long userId = userId(reply.path("sub"));
        List<String> permissions = new ArrayList<>();
        reply.path("permissions").forEach(p -> permissions.add(p.asText()));
        return Optional.of(new CoreIdentity(
                userId,
                reply.path("role").asText("").strip(),
                permissions,
                textOrNull(reply, "email"),
                textOrNull(reply, "name")));
    }

    /**
     * POST /api/v1/notifications: an in-app notification plus an email from the Core Platform
     * (channel "both"). Modules must name the recipients by their Core Platform user id.
     */
    public void notifyUser(long coreUserId, String title, String text) {
        post("/api/v1/notifications", Map.of(
                "title", title,
                "text", text,
                "category", "admissions",
                "user_ids", List.of(coreUserId),
                "channel", "both"), 201);
    }

    private JsonNode post(String path, Object body, int expectedStatus) {
        if (!isConnected()) {
            throw new CorePlatformException("The Core Platform is not configured (app.core.url, app.core.module-key).");
        }
        HttpResponse<String> response;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                    .timeout(TIMEOUT)
                    .header("X-Module-Key", moduleKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IllegalArgumentException e) {
            throw new CorePlatformException("The Core Platform URL is not valid (app.core.url).", e);
        } catch (IOException e) {
            throw new CorePlatformException("The Core Platform cannot be reached: " + ServiceUrls.describe(e), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CorePlatformException("The call to the Core Platform was interrupted.", e);
        }
        if (response.statusCode() != expectedStatus) {
            throw new CorePlatformException("The Core Platform answered " + response.statusCode() + " to " + path
                    + ": " + detail(response.body()));
        }
        try {
            return response.body().isBlank() ? json.createObjectNode() : json.readTree(response.body());
        } catch (IOException e) {
            throw new CorePlatformException("The Core Platform sent a reply that is not JSON.", e);
        }
    }

    /**
     * Team 2 reports errors as {"detail": "..."}. Anything else (an HTML error page, a stack trace) is
     * cut to one short line, so it cannot flood the logs or the stored failure reason.
     */
    private String detail(String body) {
        String detail;
        try {
            JsonNode node = json.readTree(body);
            detail = node != null && node.path("detail").isTextual() ? node.path("detail").asText() : body;
        } catch (IOException e) {
            detail = body;
        }
        return ServiceUrls.shorten(detail);
    }

    /** The Core user id: a positive whole number, sent as a JSON number or as text. */
    private static long userId(JsonNode sub) {
        long id = 0;
        if (sub.isIntegralNumber() && sub.canConvertToLong()) {
            id = sub.asLong();
        } else if (sub.isTextual()) {
            try {
                id = Long.parseLong(sub.asText().strip());
            } catch (NumberFormatException e) {
                id = 0;
            }
        }
        if (id <= 0) {
            throw new CorePlatformException("The Core Platform sent an introspection reply without a valid user id.");
        }
        return id;
    }

    private static String textOrNull(JsonNode node, String field) {
        String value = node.path(field).asText("").strip();
        return value.isEmpty() ? null : value;
    }

    /**
     * A person as the Core Platform knows them. email and name are only sent once Team 2 adds them
     * to the introspection reply (see integration-kits/team2-core); until then they are null.
     */
    public record CoreIdentity(long userId, String role, List<String> permissions, String email, String name) {

        public boolean can(String permission) {
            return permissions.contains(permission);
        }
    }

    public static class CorePlatformException extends RuntimeException {

        public CorePlatformException(String message) {
            super(message);
        }

        public CorePlatformException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
