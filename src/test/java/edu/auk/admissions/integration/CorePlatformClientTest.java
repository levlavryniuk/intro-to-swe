package edu.auk.admissions.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.auk.admissions.integration.CorePlatformClient.CorePlatformException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The client for the Core Platform (Team 2) on its own, against a fake that answers what each test sets. */
class CorePlatformClientTest {

    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicReference<String> body = new AtomicReference<>("{}");
    private HttpServer core;

    @BeforeEach
    void startCore() throws IOException {
        core = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        core.createContext("/", ex -> {
            ex.getRequestBody().readAllBytes();
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(status.get(), bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        core.start();
    }

    @AfterEach
    void stopCore() {
        core.stop(0);
    }

    private CorePlatformClient client() {
        return new CorePlatformClient("http://127.0.0.1:" + core.getAddress().getPort() + "/", "key", json);
    }

    @Test
    @DisplayName("TC-I.25 The Core user id (sub) must be a positive whole number, or the reply is not trusted")
    void subMustBeValid() {
        body.set("{\"active\":true,\"sub\":\"12\",\"role\":\"Staff\",\"permissions\":[\"modules.admissions\"]}");
        assertThat(client().introspect("t").orElseThrow().userId()).isEqualTo(12);
        body.set("{\"active\":true,\"sub\":13,\"role\":\"Staff\"}");
        assertThat(client().introspect("t").orElseThrow().userId()).isEqualTo(13);

        for (String sub : new String[] {"", ",\"sub\":\"abc\"", ",\"sub\":0", ",\"sub\":\"-3\"", ",\"sub\":1.5",
                ",\"sub\":null", ",\"sub\":\"99999999999999999999\""}) {
            body.set("{\"active\":true,\"role\":\"Staff\"" + sub + "}");
            assertThatThrownBy(() -> client().introspect("t")).as(sub).isInstanceOf(CorePlatformException.class);
        }
        // An inactive token needs no id.
        body.set("{\"active\":false}");
        assertThat(client().introspect("t")).isEmpty();
    }

    @Test
    @DisplayName("TC-I.26 A Core error message keeps the status but only a short one-line detail")
    void shortErrorMessage() {
        status.set(503);
        body.set("<html>\n<body>\r\n" + "Service Unavailable ".repeat(60) + "</body></html>");
        assertThatThrownBy(() -> client().notifyUser(5, "Title", "Text"))
                .isInstanceOf(CorePlatformException.class)
                .satisfies(e -> {
                    assertThat(e.getMessage()).contains("503").contains("/api/v1/notifications")
                            .doesNotContain("\n").doesNotContain("\r");
                    assertThat(e.getMessage().length()).isLessThan(255);
                });

        status.set(400);
        body.set("{\"detail\":\"SSO ticket is invalid, expired or already used\"}");
        assertThatThrownBy(() -> client().exchangeTicket("x"))
                .hasMessageEndingWith(": SSO ticket is invalid, expired or already used");
    }

    @Test
    @DisplayName("TC-I.27 app.core.url and app.sis.url must be http(s) URLs with a host, or the module does not start")
    void urlsCheckedAtStartup() {
        for (String bad : new String[] {"ftp://127.0.0.1:8000", "127.0.0.1:8000", "http://", "http:///path",
                "not a url", "file:/etc/passwd", "//127.0.0.1:8000"}) {
            assertThatThrownBy(() -> new CorePlatformClient(bad, "key", json)).as(bad)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("app.core.url");
            assertThatThrownBy(() -> new HttpSisGateway(bad, json)).as(bad)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("app.sis.url");
        }
        assertThat(new CorePlatformClient("", "key", json).isConnected()).isFalse();
        assertThat(new CorePlatformClient(" HTTPS://core.example.edu/ ", "key", json).isConnected()).isTrue();
        assertThatThrownBy(() -> new HttpSisGateway("", json)).isInstanceOf(IllegalStateException.class);

        // A URL that passes the check but cannot be called is a Core error (sso=failed), not a 500.
        CorePlatformClient badPort = new CorePlatformClient("http://127.0.0.1:99999", "key", json);
        assertThatThrownBy(() -> badPort.exchangeTicket("x")).isInstanceOf(CorePlatformException.class);
    }
}
