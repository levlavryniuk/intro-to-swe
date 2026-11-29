package edu.auk.admissions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.auk.admissions.domain.Lead;
import edu.auk.admissions.domain.Program;
import edu.auk.admissions.repository.InquiryRepository;
import edu.auk.admissions.repository.LeadRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * NFR-01 at the HTTP level: role checks on every state-changing staff endpoint and CSRF refusals.
 * The real cookie-to-header CSRF path is tested in RealCsrfCookieTest.
 */
class SecurityApiTest extends ApiTestBase {

    @Autowired
    LeadRepository leads;
    @Autowired
    InquiryRepository inquiries;

    private record Call(HttpMethod method, String url, String body) {
    }

    /** The data the staff calls would change, so the tests can check that nothing changed. */
    private record Target(long applicationId, Program program, LocalDate deadline, long inquiryId, long leadId) {
    }

    private Target target(String applicant) throws Exception {
        Program program = openProgram();
        long applicationId = submitApplication(applicant, program);
        String leadEmail = uniqueEmail("lead");
        postJson("/api/public/inquiries", Map.of("name", "Lead", "email", leadEmail, "programId", program.getId(),
                "promotionalOptIn", true), null).andExpect(status().isCreated());
        long leadId = leads.findByEmail(Lead.normalizeEmail(leadEmail)).orElseThrow().getId();
        long inquiryId = inquiries.findByProgramIdOrderBySubmittedAtDescIdDesc(program.getId()).get(0).getId();
        return new Target(applicationId, program, program.getDeadline(), inquiryId, leadId);
    }

    /** Every state-changing endpoint under /api/staff/**. */
    private static List<Call> staffChanges(Target t, String marker) {
        String app = "/api/staff/applications/" + t.applicationId();
        String email = "{\"subject\":\"" + marker + "\",\"body\":\"Hello\"}";
        return List.of(
                new Call(HttpMethod.POST, app + "/status", "{\"status\":\"ACCEPTED\"}"),
                new Call(HttpMethod.POST, app + "/sis-transfer", "{}"),
                new Call(HttpMethod.POST, app + "/email", email),
                new Call(HttpMethod.POST, "/api/staff/emails/group",
                        "{\"programId\":" + t.program().getId() + ",\"subject\":\"" + marker + "\",\"body\":\"Hi\"}"),
                new Call(HttpMethod.POST, "/api/staff/programs", "{\"name\":\"" + marker + "\"}"),
                new Call(HttpMethod.POST, "/api/staff/events",
                        "{\"name\":\"" + marker + "\",\"startsAt\":\"2099-01-01T10:00:00\",\"location\":\"Campus\"}"),
                new Call(HttpMethod.PUT, "/api/staff/inquiries/" + t.inquiryId() + "/interest", "{\"interest\":\"HIGH\"}"),
                new Call(HttpMethod.PUT, "/api/staff/programs/" + t.program().getId() + "/deadline",
                        "{\"deadline\":\"2099-12-31\"}"),
                new Call(HttpMethod.POST, "/api/staff/leads/" + t.leadId() + "/remove-opt-in", "{}"),
                new Call(HttpMethod.POST, "/api/staff/leads/" + t.leadId() + "/email", email));
    }

    private void assertNothingChanged(Target t, String marker) throws Exception {
        mvc.perform(get("/api/staff/applications/" + t.applicationId()).with(asStaff()))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.decisionLog.length()").value(1));
        assertThat(programs.get(t.program().getId()).getDeadline()).isEqualTo(t.deadline());
        assertThat(programs.list()).noneMatch(p -> p.getName().equals(marker));
        assertThat(events.all()).noneMatch(e -> e.getName().equals(marker));
        assertThat(inquiries.findById(t.inquiryId()).orElseThrow().getInterest()).isNull();
        assertThat(leads.findById(t.leadId()).orElseThrow().isPromotionalOptIn()).isTrue();
        verify(mail, never()).send(any());
        verify(sis, never()).sendAcceptedApplicant(any());
    }

    private void performAll(List<Call> calls, RequestPostProcessor who, int expectedStatus) throws Exception {
        for (Call call : calls) {
            var req = request(call.method(), call.url()).contentType(MediaType.APPLICATION_JSON)
                    .content(call.body()).with(csrf());
            if (who != null) {
                req.with(who);
            }
            int actual = mvc.perform(req).andReturn().getResponse().getStatus();
            assertThat(actual).as(call.method() + " " + call.url()).isEqualTo(expectedStatus);
        }
    }

    @Test
    @DisplayName("TC-S.1 A signed-in applicant with a valid CSRF token gets 403 on every staff change; nothing changes")
    void applicantCannotChangeStaffData() throws Exception {
        String applicant = newApplicant();
        Target t = target(applicant);
        String marker = uniqueName("Applicant attempt");
        performAll(staffChanges(t, marker), asApplicant(applicant), 403);
        assertNothingChanged(t, marker);
    }

    @Test
    @DisplayName("TC-S.2 A visitor (not signed in) gets 401 on every staff change; nothing changes")
    void visitorCannotChangeStaffData() throws Exception {
        Target t = target(newApplicant());
        String marker = uniqueName("Visitor attempt");
        performAll(staffChanges(t, marker), null, 401);
        assertNothingChanged(t, marker);
    }

    @Test
    @DisplayName("TC-S.3 An applicant cannot read the staff view of an application, not even their own")
    void applicantCannotReadApplicationDetail() throws Exception {
        String owner = newApplicant();
        long id = submitApplication(owner, openProgram());
        for (String who : new String[] {owner, newApplicant()}) {
            mvc.perform(get("/api/staff/applications/" + id).with(asApplicant(who)))
                    .andExpect(status().isForbidden())
                    .andExpect(content().string(not(containsString("Kyiv"))))
                    .andExpect(content().string(not(containsString("+380"))));
        }
    }

    @Test
    @DisplayName("TC-S.4 A staff decision without a CSRF token is refused; no status change and no email")
    void decisionNeedsCsrf() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        mvc.perform(post("/api/staff/applications/" + id + "/status").with(asStaff())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/staff/applications/" + id + "/status").with(asStaff()).with(csrf().useInvalidToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACCEPTED\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/staff/applications/" + id).with(asStaff())).andExpect(jsonPath("$.status").value("SUBMITTED"));
        verify(mail, never()).send(any());
    }
}
