package edu.auk.admissions.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.auk.admissions.domain.Applicant;
import edu.auk.admissions.domain.Application;
import edu.auk.admissions.domain.ApplicationStatus;
import edu.auk.admissions.domain.Program;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * The HTTP connection to Team 5's SIS (UC-15), against a fake SIS that answers like the
 * POST /api/sis/students endpoint in integration-kits/team5-sis.
 */
class HttpSisGatewayTest {

    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger answer = new AtomicInteger(201);
    private final AtomicReference<JsonNode> received = new AtomicReference<>();
    private final AtomicReference<String> replyBody = new AtomicReference<>("{}");
    private HttpServer sis;

    @BeforeEach
    void startSis() throws IOException {
        sis = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        sis.createContext("/api/sis/students", ex -> {
            received.set(json.readTree(ex.getRequestBody().readAllBytes()));
            byte[] body = replyBody.get().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(answer.get(), body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        sis.start();
    }

    @AfterEach
    void stopSis() {
        sis.stop(0);
    }

    private HttpSisGateway gateway() {
        return new HttpSisGateway("http://127.0.0.1:" + sis.getAddress().getPort() + "/", json);
    }

    private static Application acceptedApplication() {
        Application app = new Application(new Applicant("Mariia Demo", "mariia@example.com"),
                new Program("Computer Science", LocalDate.now().plusDays(30)));
        ReflectionTestUtils.setField(app, "id", 42L);
        ReflectionTestUtils.setField(app, "status", ApplicationStatus.ACCEPTED);
        return app;
    }

    @Test
    @DisplayName("TC-I.8 The accepted applicant is sent to the SIS as a new student")
    void created() {
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isTrue();
        JsonNode student = received.get();
        assertThat(student.path("id").asText()).isEqualTo("ADM-42");
        assertThat(student.path("name").asText()).isEqualTo("Mariia Demo");
        assertThat(student.path("email").asText()).isEqualTo("mariia@example.com");
        assertThat(student.path("program").asText()).isEqualTo("Computer Science");
    }

    @Test
    @DisplayName("TC-I.9 A student the SIS already has counts as transferred (repeated transfer)")
    void alreadyThere() {
        answer.set(200);
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isTrue();
    }

    @Test
    @DisplayName("TC-I.10 An SIS error or an SIS that is not running leaves the transfer pending")
    void notDone() throws IOException {
        answer.set(500);
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isFalse();

        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        HttpSisGateway down = new HttpSisGateway("http://127.0.0.1:" + freePort, json);
        assertThat(down.sendAcceptedApplicant(acceptedApplication())).isFalse();
    }

    @Test
    @DisplayName("TC-I.28 An SIS that already has a different student with this id leaves the transfer pending")
    void someoneElseHasTheId() {
        answer.set(200);
        replyBody.set("{\"id\":\"ADM-42\",\"name\":\"Other Person\",\"email\":\"other@example.com\"}");
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isFalse();

        // The same person (email case does not matter), or a reply without an email, counts as done.
        replyBody.set("{\"id\":\"ADM-42\",\"email\":\" Mariia@Example.com \"}");
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isTrue();
        // Team 5's real reply has no email: then the name decides.
        replyBody.set("{\"id\":\"ADM-42\",\"name\":\"Other Person\",\"gpa\":0.0}");
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isFalse();
        replyBody.set("{\"id\":\"ADM-42\",\"name\":\" mariia  demo \",\"gpa\":0.0}");
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isTrue();
        replyBody.set("{\"id\":\"ADM-42\",\"gpa\":0.0}");
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isTrue();
        replyBody.set("not json");
        assertThat(gateway().sendAcceptedApplicant(acceptedApplication())).isTrue();
    }
}
