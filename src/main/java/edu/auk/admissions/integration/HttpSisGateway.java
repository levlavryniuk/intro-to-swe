package edu.auk.admissions.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.auk.admissions.domain.Application;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The real connection to the Student Registration &amp; Records module (Team 5), UC-15 / FR-10.
 * Enable with app.sis.mode=http and app.sis.url (Team 5's server, e.g. http://127.0.0.1:8081).
 *
 * <p>Sends POST {app.sis.url}/api/sis/students with the accepted applicant. Team 5's SIS does not have
 * this endpoint yet: it belongs to their module, and until they add it, the implementation we wrote for
 * them is in integration-kits/team5-sis. 201 (created) and 200 (student already exists) both count as
 * done, so a retried transfer never makes a second student. When the 200 reply shows that the existing
 * student is not our applicant (a different email, or, as Team 5's Student has no email yet, a different
 * name), the id belongs to someone else (for example after the Admissions database was reset): the
 * transfer is not done and stays pending, so staff see Retry.
 */
@Component
@ConditionalOnProperty(name = "app.sis.mode", havingValue = "http")
public class HttpSisGateway implements SisGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpSisGateway.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final String baseUrl;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public HttpSisGateway(@Value("${app.sis.url:}") String baseUrl, ObjectMapper json) {
        this.baseUrl = ServiceUrls.checked("app.sis.url", baseUrl);
        if (this.baseUrl.isEmpty()) {
            throw new IllegalStateException("app.sis.mode=http needs app.sis.url, for example http://127.0.0.1:8081.");
        }
        this.json = json;
    }

    /** The SIS student id for an application; stable, so a repeated transfer finds the same student. */
    public static String studentId(Application app) {
        return "ADM-" + app.getId();
    }

    @Override
    public boolean sendAcceptedApplicant(Application app) {
        Map<String, Object> student = new LinkedHashMap<>();
        student.put("id", studentId(app));
        student.put("name", app.getApplicant().getName());
        student.put("email", app.getApplicant().getEmail());
        student.put("program", app.getProgram().getName());
        student.put("admissionStatus", app.getStatus().name());
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/sis/students"))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(student)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status == 200 && isSomeoneElse(response.body(), app.getApplicant().getEmail(), app.getApplicant().getName())) {
                log.warn("SIS transfer not done for application {}: the SIS already has a different student with id {}.",
                        app.getId(), studentId(app));
                return false;
            }
            if (status == 200 || status == 201) {
                log.info("SIS transfer done: application {} is SIS student {} (HTTP {})", app.getId(), studentId(app), status);
                return true;
            }
            log.warn("SIS refused application {}: HTTP {} {}", app.getId(), status, ServiceUrls.shorten(response.body()));
            return false;
        } catch (IllegalArgumentException e) {
            log.warn("SIS URL is not valid (app.sis.url): {}", ServiceUrls.describe(e));
            return false;
        } catch (IOException e) {
            log.warn("SIS cannot be reached at {}: {}", baseUrl, ServiceUrls.describe(e));
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * True when the SIS's "already exists" reply is about another person: its email is not ours, or, when
     * it has no email (Team 5's Student has no email field yet), its name is not ours. A reply with neither,
     * or that is not JSON, cannot be checked: it counts as ours.
     */
    private boolean isSomeoneElse(String body, String ourEmail, String ourName) {
        JsonNode existing;
        try {
            existing = body == null || body.isBlank() ? null : json.readTree(body);
        } catch (IOException e) {
            return false;
        }
        if (existing == null) {
            return false;
        }
        String theirEmail = comparable(existing.path("email"));
        if (!theirEmail.isEmpty()) {
            return !theirEmail.equals(comparable(ourEmail));
        }
        String theirName = comparable(existing.path("name"));
        return !theirName.isEmpty() && !theirName.equals(comparable(ourName));
    }

    private static String comparable(JsonNode field) {
        return field.isTextual() ? comparable(field.asText()) : "";
    }

    /** Case and extra spaces do not matter. */
    private static String comparable(String value) {
        return value == null ? "" : value.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }
}
