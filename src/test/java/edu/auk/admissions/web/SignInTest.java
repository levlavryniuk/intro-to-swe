package edu.auk.admissions.web;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

/** Local sign-in used by the React app: people sign in with the email address they registered with. */
class SignInTest extends ApiTestBase {

    private static final String WRONG_SIGN_IN = "The email address or password is not correct. Check them and try again.";

    /** 10 Cyrillic letters; each takes 2 bytes in UTF-8. */
    private static final String CYRILLIC_10 = "парольслов";

    private MockHttpSession signIn(String email, String password) throws Exception {
        return (MockHttpSession) mvc.perform(formLogin("/login").userParameter("email").user(email).password(password))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
    }

    private org.springframework.test.web.servlet.ResultActions signUp(String email, String password) throws Exception {
        return postJson("/api/public/accounts", Map.of("name", "New Applicant", "email", email, "password", password), null);
    }

    @Test
    @DisplayName("Every page of the React app is served to visitors; the data behind them stays protected")
    void appPagesArePublic() throws Exception {
        for (String page : SpaController.ROUTES) {
            mvc.perform(get(page)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        }
        mvc.perform(get("/api/staff/overview")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("A new applicant signs in with the email and password from sign-up")
    void applicantSignsIn() throws Exception {
        String email = uniqueEmail("newapplicant");
        signUp(email, "secret-pass-1").andExpect(status().isCreated());

        mvc.perform(formLogin("/login").userParameter("email").user(email).password("secret-pass-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("APPLICANT"));
    }

    @Test
    @DisplayName("Staff are told they signed in as staff")
    void staffSignsIn() throws Exception {
        mvc.perform(formLogin("/login").userParameter("email").user(staffEmail).password("password-123"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STAFF"));
    }

    @Test
    @DisplayName("A wrong password is refused with a message")
    void wrongPassword() throws Exception {
        mvc.perform(formLogin("/login").userParameter("email").user(staffEmail).password("wrong"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(WRONG_SIGN_IN));
    }

    @Test
    @DisplayName("Signing out answers 204 No Content")
    void signOut() throws Exception {
        MockHttpSession session = signIn(staffEmail, "password-123");
        mvc.perform(get("/api/staff/overview").session(session)).andExpect(status().isOk());

        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(status().isNoContent());

        mvc.perform(get("/api/staff/overview").session(session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/public/me").session(session)).andExpect(jsonPath("$.authenticated").value(false));
    }

    // ---- Security of sign-in, sign-out and sign-up ----

    @Test
    @DisplayName("TC-S.8 Sign-out without the CSRF token is refused and the session stays signed in")
    void signOutNeedsCsrf() throws Exception {
        MockHttpSession session = signIn(staffEmail, "password-123");
        mvc.perform(post("/logout").session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/staff/overview").session(session)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("TC-S.9 Sign-in without the CSRF token is refused")
    void signInNeedsCsrf() throws Exception {
        mvc.perform(post("/login").param("email", staffEmail).param("password", "password-123"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("TC-S.10 Sign-up with an email that already has an account, in other letter case, is refused")
    void duplicateSignUp() throws Exception {
        String email = uniqueEmail("dup");
        signUp(email, "secret-pass-1").andExpect(status().isCreated());
        signUp(email.toUpperCase(Locale.ROOT), "other-pass-2")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("An account with this email address already exists."));
        signUp(staffEmail, "other-pass-2").andExpect(status().isConflict());
    }

    @Test
    @DisplayName("TC-S.11 A password shorter than 8 characters is reported on the password field")
    void shortPassword() throws Exception {
        signUp(uniqueEmail("short"), "1234567")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.password").value("Use at least 8 characters."));
    }

    @Test
    @DisplayName("TC-S.12 An unknown email gets the same sign-in message as a wrong password")
    void unknownEmailSameMessage() throws Exception {
        mvc.perform(formLogin("/login").userParameter("email").user(uniqueEmail("nobody")).password("password-123"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value(WRONG_SIGN_IN));
    }

    @Test
    @DisplayName("TC-S.13 A password over 72 characters is reported on the password field, not a server error")
    void passwordTooLong() throws Exception {
        signUp(uniqueEmail("long"), "p".repeat(80))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.password").value("Use at most 72 characters."));
        String exactly72 = uniqueEmail("max");
        signUp(exactly72, "p".repeat(72)).andExpect(status().isCreated());
        signIn(exactly72, "p".repeat(72));
    }

    @Test
    @DisplayName("TC-S.14 Cyrillic passwords count in bytes: 30 letters (60 bytes) work, 40 letters (80 bytes) are refused")
    void cyrillicPasswordBytes() throws Exception {
        String email = uniqueEmail("cyrillic");
        String password30 = CYRILLIC_10.repeat(3);
        signUp(email, password30).andExpect(status().isCreated());
        signIn(email, password30);

        String tooLongEmail = uniqueEmail("cyrillic-long");
        signUp(tooLongEmail, CYRILLIC_10.repeat(4))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Check the highlighted fields."))
                .andExpect(jsonPath("$.fieldErrors.password").value(org.hamcrest.Matchers.containsString("too long")));
        // Nothing was created, so the same email can still sign up.
        signUp(tooLongEmail, password30).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("TC-S.15 A sign-up email over 254 characters is reported on the email field")
    void signUpEmailTooLong() throws Exception {
        signUp(VisitorApiTest.tooLongEmail(), "secret-pass-1")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.email").value("Use at most 254 characters."));
    }
}
