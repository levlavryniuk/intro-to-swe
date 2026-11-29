package edu.auk.admissions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import edu.auk.admissions.domain.Applicant;
import edu.auk.admissions.domain.BusinessRuleException;
import edu.auk.admissions.domain.StaffMember;
import edu.auk.admissions.domain.User;
import edu.auk.admissions.repository.UserRepository;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Integration with the Core Platform (Team 2): health, reports, sign-in with a one-use ticket and
 * notifications. A small fake Core Platform answers like Team 2's API (BACKEND_DESIGN.md):
 * tickets "ticket-&lt;kind&gt;-&lt;id&gt;" become tokens "token-&lt;kind&gt;-&lt;id&gt;", and introspection
 * reads the kind and id back from the token. Kinds applicant, staff and admin are the three Core roles;
 * the other kinds are replies the module must not trust (see the fake at the end). A test can give a
 * Core user an email with {@link #CORE_EMAILS}.
 */
class CorePlatformIntegrationTest extends ApiTestBase {

    private static final String MODULE_KEY = "test-admissions-key";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final AtomicLong CORE_IDS = new AtomicLong(1000);
    private static final List<JsonNode> NOTIFICATIONS = new CopyOnWriteArrayList<>();
    /** Email the fake Core sends for a Core user id (applicant and staff kinds). */
    private static final Map<Long, String> CORE_EMAILS = new ConcurrentHashMap<>();
    private static final AtomicInteger INTROSPECTIONS = new AtomicInteger();
    private static final HttpServer CORE = startFakeCore();

    @Autowired
    private UserRepository users;

    @DynamicPropertySource
    static void core(DynamicPropertyRegistry registry) {
        registry.add("app.core.url", () -> "http://127.0.0.1:" + CORE.getAddress().getPort());
        registry.add("app.core.module-key", () -> MODULE_KEY);
    }

    @AfterAll
    static void stopCore() {
        CORE.stop(0);
    }

    @BeforeEach
    void clearNotifications() {
        NOTIFICATIONS.clear();
    }

    @Test
    @DisplayName("TC-I.1 The health check answers UP without signing in")
    void health() throws Exception {
        mvc.perform(get("/api/integration/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    @DisplayName("TC-I.2 Reports need an active Core token with reports.view, then list the pipeline numbers")
    void reports() throws Exception {
        mvc.perform(get("/api/integration/reports").param("period", "Fall 2026"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/integration/reports").param("period", "Fall 2026")
                        .header("Authorization", "Bearer token-inactive-1"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/integration/reports").param("period", "Fall 2026")
                        .header("Authorization", "Bearer token-applicant-" + CORE_IDS.incrementAndGet()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").exists());
        mvc.perform(get("/api/integration/reports").param("period", "Fall 2026")
                        .header("Authorization", "Bearer token-admin-" + CORE_IDS.incrementAndGet()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].metric").value("inquiries"))
                .andExpect(jsonPath("$.rows[?(@.metric == 'status_accepted')]").exists());
        mvc.perform(get("/api/integration/reports").param("period", "Fall 2026").param("faculty_id", "7")
                        .header("Authorization", "Bearer token-admin-" + CORE_IDS.incrementAndGet()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows.length()").value(0));
    }

    @Test
    @DisplayName("TC-I.3 An applicant who opens Admissions from the Core Platform is signed in here")
    void applicantSignIn() throws Exception {
        long coreId = CORE_IDS.incrementAndGet();
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + coreId).session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/applicant"));
        mvc.perform(get("/api/public/me").session(session))
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.role").value("APPLICANT"));
        User user = users.findByPlatformUserId("core-" + coreId).orElseThrow();
        // Team 2's introspection does not send email or name yet: placeholders are used.
        assertThat(user.getEmail()).isEqualTo("core-user-" + coreId + "@core-platform.invalid");
    }

    @Test
    @DisplayName("TC-I.4 Staff are signed in with the name and email from the Core Platform, once per person")
    void staffSignIn() throws Exception {
        long coreId = CORE_IDS.incrementAndGet();
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + coreId).session(new MockHttpSession()))
                    .andExpect(redirectedUrl("/staff"));
        }
        User user = users.findByPlatformUserId("core-" + coreId).orElseThrow();
        assertThat(user.getName()).isEqualTo("Core Staff " + coreId);
        assertThat(user.getEmail()).isEqualTo("staff-" + coreId + "@coreplatform.dev");
        assertThat(users.findAll().stream().filter(u -> ("core-" + coreId).equals(u.getPlatformUserId()))).hasSize(1);
    }

    @Test
    @DisplayName("TC-I.5 A bad ticket or a person without Admissions access is sent back to the sign-in page")
    void signInRefused() throws Exception {
        mvc.perform(get("/sso").param("sso_ticket", "used-ticket"))
                .andExpect(redirectedUrl("/login?sso=failed"));
        mvc.perform(get("/sso"))
                .andExpect(redirectedUrl("/login?sso=failed"));
        mvc.perform(get("/sso").param("sso_ticket", "ticket-inactive-" + CORE_IDS.incrementAndGet()))
                .andExpect(redirectedUrl("/login?sso=denied"));
    }

    @Test
    @DisplayName("TC-I.6 A local account with the same email is linked on the first Core sign-in")
    void linkExistingAccount() throws Exception {
        long coreId = CORE_IDS.incrementAndGet();
        String email = "staff-" + coreId + "@coreplatform.dev";
        accounts.createStaff("Local Staff", email, "password-123");
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + coreId)).andExpect(redirectedUrl("/staff"));
        assertThat(users.findByEmailIgnoreCase(email).orElseThrow().getPlatformUserId()).isEqualTo("core-" + coreId);
    }

    @Test
    @DisplayName("TC-I.7 Decision emails to a Core applicant go out as Core notifications; others use the mail gateway")
    void notifications() throws Exception {
        long coreId = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + coreId)).andExpect(redirectedUrl("/applicant"));
        String coreApplicant = users.findByPlatformUserId("core-" + coreId).orElseThrow().getEmail();

        clearInvocations(mail);
        long coreApplication = submitApplication(coreApplicant, openProgram());
        recordDecision(coreApplication, "UNDER_REVIEW", null).andExpect(status().isOk());
        assertThat(NOTIFICATIONS).hasSize(1);
        JsonNode sent = NOTIFICATIONS.get(0);
        assertThat(sent.path("user_ids").get(0).asLong()).isEqualTo(coreId);
        assertThat(sent.path("channel").asText()).isEqualTo("both");
        assertThat(sent.path("title").asText()).startsWith("Your application to");
        verify(mail, never()).send(any());

        long localApplication = submitApplication(newApplicant(), openProgram());
        recordDecision(localApplication, "UNDER_REVIEW", null).andExpect(status().isOk());
        assertThat(NOTIFICATIONS).hasSize(1);
        verify(mail).send(any());
    }

    @Test
    @DisplayName("TC-I.11 A Core role other than Applicant, Staff or Administrator, or no role, is denied")
    void unknownRoleDenied() throws Exception {
        long student = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-student-" + student))
                .andExpect(redirectedUrl("/login?sso=denied"));
        long noRole = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-norole-" + noRole))
                .andExpect(redirectedUrl("/login?sso=denied"));
        assertThat(users.findByPlatformUserId("core-" + student)).isEmpty();
        assertThat(users.findByPlatformUserId("core-" + noRole)).isEmpty();
        // Administrator is staff here.
        long admin = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-admin-" + admin)).andExpect(redirectedUrl("/staff"));
    }

    @Test
    @DisplayName("TC-I.12 An active Core reply without a positive numeric user id is not trusted")
    void invalidUserId() throws Exception {
        for (String kind : List.of("nosub", "badsub", "zerosub")) {
            mvc.perform(get("/sso").param("sso_ticket", "ticket-" + kind + "-" + CORE_IDS.incrementAndGet()))
                    .andExpect(redirectedUrl("/login?sso=failed"));
        }
        assertThat(users.findByPlatformUserId("core-0")).isEmpty();
        mvc.perform(get("/api/integration/reports").header("Authorization", "Bearer token-nosub-1"))
                .andExpect(status().isBadGateway());
    }

    @Test
    @DisplayName("TC-I.13 A person whose Core role changed after the first sign-in is denied")
    void roleChangedInCore() throws Exception {
        long demoted = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + demoted)).andExpect(redirectedUrl("/staff"));
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + demoted).session(session))
                .andExpect(redirectedUrl("/login?sso=denied"));
        mvc.perform(get("/api/staff/applications").session(session)).andExpect(status().isUnauthorized());

        long promoted = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + promoted)).andExpect(redirectedUrl("/applicant"));
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + promoted))
                .andExpect(redirectedUrl("/login?sso=denied"));
        assertThat(users.findByPlatformUserId("core-" + promoted).orElseThrow()).isInstanceOf(Applicant.class);
    }

    @Test
    @DisplayName("TC-I.14 A Core applicant whose email belongs to a local staff account is denied, not signed in as staff")
    void applicantWithStaffEmail() throws Exception {
        long coreId = CORE_IDS.incrementAndGet();
        CORE_EMAILS.put(coreId, staffEmail.toUpperCase());
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + coreId).session(session))
                .andExpect(redirectedUrl("/login?sso=denied"));
        mvc.perform(get("/api/public/me").session(session)).andExpect(jsonPath("$.authenticated").value(false));
        assertThat(users.findByEmailIgnoreCase(staffEmail).orElseThrow().getPlatformUserId()).startsWith("local-");
        assertThat(users.findByPlatformUserId("core-" + coreId)).isEmpty();
    }

    @Test
    @DisplayName("TC-I.15 A local applicant account with the same email is not linked: sso=exists, or denied for Core staff")
    void localApplicantNotLinked() throws Exception {
        String email = newApplicant();
        long coreApplicant = CORE_IDS.incrementAndGet();
        CORE_EMAILS.put(coreApplicant, email);
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + coreApplicant))
                .andExpect(redirectedUrl("/login?sso=exists"));
        long coreStaff = CORE_IDS.incrementAndGet();
        CORE_EMAILS.put(coreStaff, email);
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + coreStaff))
                .andExpect(redirectedUrl("/login?sso=denied"));
        assertThat(users.findByEmailIgnoreCase(email).orElseThrow().getPlatformUserId()).startsWith("local-");
        assertThat(users.findByPlatformUserId("core-" + coreApplicant)).isEmpty();
        assertThat(users.findByPlatformUserId("core-" + coreStaff)).isEmpty();
    }

    @Test
    @DisplayName("TC-I.16 A local account already linked to one Core user is not taken over by another with the same email")
    void existingLinkKept() throws Exception {
        long first = CORE_IDS.incrementAndGet();
        String email = "staff-" + first + "@coreplatform.dev";
        accounts.createStaff("Local Staff", email, "password-123");
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + first)).andExpect(redirectedUrl("/staff"));
        long second = CORE_IDS.incrementAndGet();
        CORE_EMAILS.put(second, email);
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-" + second))
                .andExpect(redirectedUrl("/login?sso=denied"));
        assertThat(users.findByEmailIgnoreCase(email).orElseThrow().getPlatformUserId()).isEqualTo("core-" + first);
    }

    @Test
    @DisplayName("TC-I.17 A Core name over 200 characters is cut; an email over 254 characters is replaced by the placeholder")
    void longNameAndEmail() throws Exception {
        long longName = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-longname-" + longName)).andExpect(redirectedUrl("/staff"));
        User staff = users.findByPlatformUserId("core-" + longName).orElseThrow();
        assertThat(staff).isInstanceOf(StaffMember.class);
        assertThat(staff.getName()).hasSize(200);

        long longEmail = CORE_IDS.incrementAndGet();
        mvc.perform(get("/sso").param("sso_ticket", "ticket-longemail-" + longEmail))
                .andExpect(redirectedUrl("/applicant"));
        assertThat(users.findByPlatformUserId("core-" + longEmail).orElseThrow().getEmail())
                .isEqualTo("core-user-" + longEmail + "@core-platform.invalid");
    }

    @Test
    @DisplayName("TC-I.18 A Core account that cannot be saved ends on the sign-in page (sso=failed), not an error page")
    void accountCannotBeSaved() throws Exception {
        long coreId = CORE_IDS.incrementAndGet();
        // Someone already holds the placeholder email (only possible before local sign-up refused it).
        users.save(new Applicant("Squatter", "core-user-" + coreId + "@core-platform.invalid"));
        mvc.perform(get("/sso").param("sso_ticket", "ticket-applicant-" + coreId))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?sso=failed"));
        assertThat(users.findByPlatformUserId("core-" + coreId)).isEmpty();
    }

    @Test
    @DisplayName("TC-I.19 Local sign-up refuses emails of the Core placeholder domain")
    void placeholderDomainRefused() throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("name", "Squatter");
        body.put("email", "core-user-1@Core-Platform.invalid");
        body.put("password", "password-123");
        mvc.perform(post("/api/public/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(body)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("This email address cannot be used here. Use your own email address."));
        assertThatThrownBy(() -> accounts.createStaff("Squatter", "x@core-platform.invalid", "password-123"))
                .isInstanceOf(BusinessRuleException.class);
        assertThat(users.findByEmailIgnoreCase("core-user-1@core-platform.invalid")).isEmpty();
    }

    @Test
    @DisplayName("TC-I.20 A Core error or a reply that is not JSON gives sso=failed, and 502 for reports")
    void coreErrors() throws Exception {
        for (String ticket : List.of("exchange-broken", "exchange-garbage",
                "ticket-broken-" + CORE_IDS.incrementAndGet(), "ticket-garbage-" + CORE_IDS.incrementAndGet())) {
            mvc.perform(get("/sso").param("sso_ticket", ticket))
                    .andExpect(redirectedUrl("/login?sso=failed"));
        }
        for (String token : List.of("token-broken-1", "token-garbage-1")) {
            mvc.perform(get("/api/integration/reports").header("Authorization", "Bearer " + token))
                    .andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.detail").value("The Core Platform could not check the token."));
        }
    }

    @Test
    @DisplayName("TC-I.21 Reports answer 401 to a Basic header or a token over 4096 characters without asking the Core")
    void reportsRefuseBadHeaders() throws Exception {
        int before = INTROSPECTIONS.get();
        mvc.perform(get("/api/integration/reports").header("Authorization", "Basic dXNlcjpwYXNz"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/integration/reports").header("Authorization", "Bearer "))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/integration/reports").header("Authorization", "Bearer token-admin-" + "9".repeat(4100)))
                .andExpect(status().isUnauthorized());
        assertThat(INTROSPECTIONS.get()).isEqualTo(before);
    }

    @Test
    @DisplayName("TC-I.22 Signing in through the Core gives a new session id and clears the old CSRF token")
    void newSessionAndCsrfToken() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String before = session.getId();
        MockHttpServletResponse response = mvc.perform(get("/sso")
                        .param("sso_ticket", "ticket-applicant-" + CORE_IDS.incrementAndGet())
                        .session(session).cookie(new Cookie("XSRF-TOKEN", "token-from-before-sign-in")))
                .andExpect(redirectedUrl("/applicant"))
                .andReturn().getResponse();
        assertThat(session.getId()).isNotEqualTo(before);
        Cookie xsrf = response.getCookie("XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        assertThat(xsrf.getMaxAge()).isZero();
        assertThat(xsrf.getValue()).isNullOrEmpty();
        mvc.perform(get("/api/public/me").session(session)).andExpect(jsonPath("$.role").value("APPLICANT"));
    }

    // ---- fake Core Platform -------------------------------------------------------------------------

    private static HttpServer startFakeCore() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/auth/module-exchange", ex -> {
                JsonNode body = readModuleRequest(ex);
                if (body == null) return;
                String ticket = body.path("ticket").asText();
                switch (ticket) {
                    case "exchange-broken" -> replyRaw(ex, 500, "<html><body>Internal Server Error\n" + "x".repeat(1000)
                            + "</body></html>", "text/html");
                    case "exchange-garbage" -> replyRaw(ex, 200, "<html>not json</html>", "text/html");
                    default -> {
                        if (!ticket.startsWith("ticket-")) {
                            reply(ex, 400, Map.of("detail", "SSO ticket is invalid, expired or already used"));
                            return;
                        }
                        reply(ex, 200, Map.of("access_token", "token-" + ticket.substring(7), "token_type", "bearer",
                                "module", "admissions"));
                    }
                }
            });
            server.createContext("/api/v1/auth/introspect", ex -> {
                JsonNode body = readModuleRequest(ex);
                if (body == null) return;
                INTROSPECTIONS.incrementAndGet();
                String[] parts = body.path("token").asText().split("-");
                String kind = parts.length == 3 ? parts[1] : "inactive";
                long id = parts.length == 3 ? Long.parseLong(parts[2]) : 0;
                List<String> admissions = List.of("modules.admissions");
                switch (kind) {
                    case "applicant" -> {
                        Map<String, Object> reply = person(id, "Applicant", admissions);
                        if (CORE_EMAILS.containsKey(id)) {
                            reply.put("email", CORE_EMAILS.get(id));
                        }
                        reply(ex, 200, reply);
                    }
                    case "staff" -> {
                        Map<String, Object> reply = person(id, "Staff", admissions);
                        reply.put("email", CORE_EMAILS.getOrDefault(id, "staff-" + id + "@coreplatform.dev"));
                        reply.put("name", "Core Staff " + id);
                        reply(ex, 200, reply);
                    }
                    case "admin" -> reply(ex, 200, person(id, "Administrator", List.of("modules.admissions", "reports.view")));
                    // Replies Admissions must not trust:
                    case "student" -> reply(ex, 200, person(id, "Student", admissions));
                    case "norole" -> {
                        Map<String, Object> reply = person(id, "", admissions);
                        reply.remove("role");
                        reply(ex, 200, reply);
                    }
                    case "nosub" -> {
                        Map<String, Object> reply = person(id, "Staff", List.of("modules.admissions", "reports.view"));
                        reply.remove("sub");
                        reply(ex, 200, reply);
                    }
                    case "badsub" -> {
                        Map<String, Object> reply = person(id, "Staff", admissions);
                        reply.put("sub", "u-" + id);
                        reply(ex, 200, reply);
                    }
                    case "zerosub" -> {
                        Map<String, Object> reply = person(id, "Staff", admissions);
                        reply.put("sub", 0);
                        reply(ex, 200, reply);
                    }
                    case "longname" -> {
                        Map<String, Object> reply = person(id, "Staff", admissions);
                        reply.put("name", "N".repeat(300));
                        reply(ex, 200, reply);
                    }
                    case "longemail" -> {
                        Map<String, Object> reply = person(id, "Applicant", admissions);
                        reply.put("email", "e".repeat(300) + "@example.com");
                        reply(ex, 200, reply);
                    }
                    case "broken" -> replyRaw(ex, 500, "{\"trace\":\"" + "x".repeat(1000) + "\"}", "application/json");
                    case "garbage" -> replyRaw(ex, 200, "<html>Sign in to the proxy</html>", "text/html");
                    default -> reply(ex, 200, Map.of("active", false));
                }
            });
            server.createContext("/api/v1/notifications", ex -> {
                JsonNode body = readModuleRequest(ex);
                if (body == null) return;
                NOTIFICATIONS.add(body);
                reply(ex, 201, Map.of("recipients", 1));
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An active introspection reply, as Team 2 sends it (sub is a string there). */
    private static Map<String, Object> person(long id, String role, List<String> permissions) {
        Map<String, Object> reply = new HashMap<>();
        reply.put("active", true);
        reply.put("sub", String.valueOf(id));
        reply.put("role", role);
        reply.put("permissions", permissions);
        reply.put("module", "admissions");
        return reply;
    }

    /** The JSON body, or null after answering 401 when the module key is wrong. */
    private static JsonNode readModuleRequest(HttpExchange ex) throws IOException {
        byte[] raw = ex.getRequestBody().readAllBytes();
        if (!MODULE_KEY.equals(ex.getRequestHeaders().getFirst("X-Module-Key"))) {
            reply(ex, 401, Map.of("detail", "Invalid module credentials"));
            return null;
        }
        return MAPPER.readTree(raw);
    }

    private static void reply(HttpExchange ex, int status, Object body) throws IOException {
        replyRaw(ex, status, MAPPER.writeValueAsString(body), "application/json");
    }

    private static void replyRaw(HttpExchange ex, int status, String body, String contentType) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
