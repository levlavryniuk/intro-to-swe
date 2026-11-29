package edu.auk.admissions.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The module on its own, without the Core Platform (app.core.url empty): the Core routes answer with a
 * clear refusal instead of an error. Also the Core role allowlist of {@link CoreSignInController}.
 */
@SpringBootTest(properties = {"app.demo-data=false", "app.storage.dir=target/test-uploads",
        "app.core.url=", "app.core.module-key="})
@AutoConfigureMockMvc
class CoreNotConfiguredTest {

    @Autowired
    private MockMvc mvc;

    @Test
    @DisplayName("TC-I.23 Without a Core Platform, /sso sends people to sign in locally and reports answer 503")
    void coreNotConfigured() throws Exception {
        mvc.perform(get("/sso").param("sso_ticket", "ticket-staff-1"))
                .andExpect(redirectedUrl("/login?sso=failed"));
        mvc.perform(get("/api/integration/reports").header("Authorization", "Bearer token-admin-1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").exists());
        mvc.perform(get("/api/integration/health")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("TC-I.24 Only the Core roles Applicant, Staff and Administrator map to a local role")
    void roleAllowlist() {
        assertThat(CoreSignInController.localRole("Applicant")).isEqualTo(Roles.APPLICANT);
        assertThat(CoreSignInController.localRole(" staff ")).isEqualTo(Roles.STAFF);
        assertThat(CoreSignInController.localRole("ADMINISTRATOR")).isEqualTo(Roles.STAFF);
        for (String other : new String[] {"Student", "Faculty", "Registrar", "Staff Member", "", "  "}) {
            assertThat(CoreSignInController.localRole(other)).as(other).isNull();
        }
        assertThat(CoreSignInController.localRole(null)).isNull();
    }
}
