package edu.auk.admissions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The CSRF wiring the React app relies on, with the real CookieCsrfTokenRepository: the XSRF-TOKEN cookie
 * from the server is sent back in the X-XSRF-TOKEN header.
 * <p>
 * Spring Security Test's csrf() post-processor permanently replaces the token repository of the shared
 * CsrfFilter (with a session-based test repository) the first time any test uses it. So this class runs
 * in its own Spring context (the property below only makes the context different) and must never use
 * csrf(), postJson(), formLogin() or submitApplication().
 */
@TestPropertySource(properties = "test.context=real-csrf-cookie")
class RealCsrfCookieTest extends ApiTestBase {

    private static final String XSRF_COOKIE = "XSRF-TOKEN";
    private static final String XSRF_HEADER = "X-XSRF-TOKEN";


    private static Cookie xsrfCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(XSRF_COOKIE);
        assertThat(cookie).as("XSRF-TOKEN cookie").isNotNull();
        assertThat(cookie.getValue()).isNotBlank();
        assertThat(cookie.isHttpOnly()).as("the app must be able to read it").isFalse();
        return cookie;
    }

    private String signUpBody(String email) throws Exception {
        return toJson(Map.of("name", "Cookie Applicant", "email", email, "password", "cookie-pass-1"));
    }

    @Test
    @DisplayName("TC-S.5 The XSRF-TOKEN cookie from the server, sent back in X-XSRF-TOKEN, is accepted; a wrong or missing one is not")
    void realCsrfCookieIsAcceptedInHeader() throws Exception {
        Cookie cookie = xsrfCookie(mvc.perform(get("/api/public/me")).andExpect(status().isOk()).andReturn());

        String refused = uniqueEmail("refused");
        mvc.perform(post("/api/public/accounts").contentType(MediaType.APPLICATION_JSON).content(signUpBody(refused))
                        .cookie(cookie).header(XSRF_HEADER, "not-the-token"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/public/accounts").contentType(MediaType.APPLICATION_JSON).content(signUpBody(refused))
                        .header(XSRF_HEADER, cookie.getValue()))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/public/accounts").contentType(MediaType.APPLICATION_JSON).content(signUpBody(refused))
                        .cookie(cookie))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/public/accounts").contentType(MediaType.APPLICATION_JSON)
                        .content(signUpBody(uniqueEmail("accepted")))
                        .cookie(cookie).header(XSRF_HEADER, cookie.getValue()))
                .andExpect(status().isCreated());
        // The refused sign-up really did not happen.
        mvc.perform(post("/api/public/accounts").contentType(MediaType.APPLICATION_JSON).content(signUpBody(refused))
                        .cookie(cookie).header(XSRF_HEADER, cookie.getValue()))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("TC-S.7 Real sign-in with the cookie token; the token changes at sign-in and the new one works for staff changes")
    void realSignInFlowWithCsrfCookie() throws Exception {
        Cookie before = xsrfCookie(mvc.perform(get("/api/public/me")).andReturn());

        mvc.perform(post("/login").param("email", staffEmail).param("password", "password-123"))
                .andExpect(status().isForbidden());
        MvcResult signedIn = mvc.perform(post("/login").param("email", staffEmail).param("password", "password-123")
                        .cookie(before).header(XSRF_HEADER, before.getValue()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STAFF"))
                .andReturn();
        MockHttpSession session = (MockHttpSession) signedIn.getRequest().getSession(false);
        assertThat(session).isNotNull();

        // As the app does after sign-in: ask who is signed in, which also hands out the new token.
        Cookie after = xsrfCookie(mvc.perform(get("/api/public/me").session(session))
                .andExpect(jsonPath("$.authenticated").value(true))
                .andReturn());
        assertThat(after.getValue()).isNotEqualTo(before.getValue());

        String name = uniqueName("Cookie program");
        mvc.perform(post("/api/staff/programs").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", name))))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/staff/programs").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", name))).cookie(after).header(XSRF_HEADER, "wrong"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/staff/programs").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(toJson(Map.of("name", name))).cookie(after).header(XSRF_HEADER, after.getValue()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
    }
}
