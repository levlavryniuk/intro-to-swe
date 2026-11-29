package edu.auk.admissions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.auk.admissions.domain.Application;
import edu.auk.admissions.domain.DocumentType;
import edu.auk.admissions.domain.EmailMessage;
import edu.auk.admissions.domain.Program;
import edu.auk.admissions.repository.ApplicationRepository;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

/** UC-8 Review Application, UC-9 Record Decision, UC-15 Transfer Accepted Applicant to SIS. */
class StaffApplicationApiTest extends ApiTestBase {

    private static final String URL = "/api/staff/applications";

    @Autowired
    ApplicationRepository applications;
    @Autowired
    TransactionTemplate tx;

    private String storagePath(long applicationId, DocumentType type) {
        return tx.execute(s -> applications.findById(applicationId).orElseThrow()
                .documentOf(type).orElseThrow().getStoragePath());
    }

    // ---- UC-8 Review Application ----

    @Test
    @DisplayName("TC-8.1 The list can be narrowed by program, by status, or both")
    void filters() throws Exception {
        Program a = openProgram();
        Program b = openProgram();
        long a1 = submitApplication(newApplicant(), a);
        long a2 = submitApplication(newApplicant(), a);
        long b1 = submitApplication(newApplicant(), b);
        recordDecision(a2, "UNDER_REVIEW", null).andExpect(status().isOk());

        mvc.perform(get(URL).param("programId", a.getId().toString()).with(asStaff()))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[*].id").value(not(hasItem((int) b1))));
        mvc.perform(get(URL).param("programId", a.getId().toString()).param("status", "UNDER_REVIEW").with(asStaff()))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(a2));
        mvc.perform(get(URL).param("status", "SUBMITTED").with(asStaff()))
                .andExpect(jsonPath("$[*].status").value(everyItem(is("SUBMITTED"))))
                .andExpect(jsonPath("$[*].id").value(hasItem((int) a1)));
        mvc.perform(get(URL).param("programId", b.getId().toString()).param("status", "ACCEPTED").with(asStaff()))
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("TC-8.2/8.5 The review screen shows the applicant, program, status, documents and decision log")
    void detail() throws Exception {
        Program program = openProgram();
        long id = submitApplication(newApplicant(), program);

        mvc.perform(get(URL + "/" + id).with(asStaff()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.program.name").value(program.getName()))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.lastSchool").value("Kyiv Lyceum No. 1"))
                .andExpect(jsonPath("$.documents.length()").value(3))
                .andExpect(jsonPath("$.decisionLog[0].newStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$.decisionLog[0].changedBy").exists())
                .andExpect(jsonPath("$.decisionLog[0].changedAt").exists());
    }

    @Test
    @DisplayName("TC-8.3 Staff can open each of the three documents as a PDF")
    void openDocuments() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        for (String type : new String[] {"TRANSCRIPT", "PROOF_OF_IDENTITY", "MOTIVATION_ESSAY"}) {
            mvc.perform(get(URL + "/" + id + "/documents/" + type).with(asStaff()))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andExpect(content().string(containsString("%PDF-")));
        }
    }

    @Test
    @DisplayName("TC-8.6 A document with a Cyrillic file name is served with a UTF-8 file name; odd characters stay harmless")
    void unicodeDocumentName() throws Exception {
        String cyrillic = "атестат"; // "atestat"
        String body = mvc.perform(applicationForm("/api/applicant/application")
                        .file(new MockMultipartFile("transcript", cyrillic + ".pdf", "application/pdf",
                                "%PDF-1.4 transcript".getBytes()))
                        .file(new MockMultipartFile("proofOfIdentity", "id\"card\r\nSet-Cookie: x=y.pdf",
                                "application/pdf", "%PDF-1.4 id".getBytes()))
                        .file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long id = json.readTree(body).path("application").path("id").asLong();

        String transcriptHeader = mvc.perform(get(URL + "/" + id + "/documents/TRANSCRIPT").with(asStaff()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
        assertThat(transcriptHeader)
                .startsWith("inline;")
                .contains("filename*=UTF-8''" + URLEncoder.encode(cyrillic, StandardCharsets.UTF_8) + ".pdf");

        var identity = mvc.perform(get(URL + "/" + id + "/documents/PROOF_OF_IDENTITY").with(asStaff()))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andReturn().getResponse();
        assertThat(identity.getHeaders(HttpHeaders.CONTENT_DISPOSITION)).hasSize(1);
        assertThat(identity.getHeader(HttpHeaders.CONTENT_DISPOSITION)).doesNotContain("\r", "\n");
    }

    @Test
    @DisplayName("TC-8.7 A document whose file is missing on the disk gives 404 with a message, not a server error")
    void missingDocumentFile() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        Files.delete(Path.of("target/test-uploads").resolve(storagePath(id, DocumentType.TRANSCRIPT)));

        mvc.perform(get(URL + "/" + id + "/documents/TRANSCRIPT").with(asStaff()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(containsString("could not be found")));
        mvc.perform(get(URL + "/" + id + "/documents/MOTIVATION_ESSAY").with(asStaff()))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("TC-8.8 A wrong id, status or document type in the address gives 400")
    void invalidPathValues() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        mvc.perform(get(URL + "/abc").with(asStaff()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Some of the values are not in the expected format."));
        mvc.perform(get(URL).param("status", "FOO").with(asStaff())).andExpect(status().isBadRequest());
        mvc.perform(get(URL + "/" + id + "/documents/PASSPORT").with(asStaff())).andExpect(status().isBadRequest());
        mvc.perform(get(URL + "/999999999").with(asStaff()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Application not found."));
    }

    @Test
    @DisplayName("TC-8.4 Documents are not reachable by visitors or applicants")
    void documentsProtected() throws Exception {
        String owner = newApplicant();
        long id = submitApplication(owner, openProgram());
        String docUrl = URL + "/" + id + "/documents/TRANSCRIPT";

        mvc.perform(get(docUrl)).andExpect(status().isUnauthorized());
        mvc.perform(get(docUrl).with(asApplicant(owner))).andExpect(status().isForbidden());
        mvc.perform(get(docUrl).with(asApplicant(newApplicant()))).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("TC-A.2 An applicant cannot reach the staff API")
    void applicantBlocked() throws Exception {
        String applicant = newApplicant();
        mvc.perform(get(URL).with(asApplicant(applicant))).andExpect(status().isForbidden());
        mvc.perform(get("/api/staff/overview").with(asApplicant(applicant))).andExpect(status().isForbidden());
    }

    // ---- UC-9 Record Decision ----

    @Test
    @DisplayName("TC-9.1 A new status is saved, logged with the staff member and emailed to the applicant")
    void recordDecisionBasic() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());

        recordDecision(id, "UNDER_REVIEW", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.application.decisionLog.length()").value(2))
                .andExpect(jsonPath("$.application.decisionLog[1].oldStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$.application.decisionLog[1].newStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.application.decisionLog[1].changedBy").value("Staff " + staffEmail))
                .andExpect(jsonPath("$.email.status").value("SENT"))
                .andExpect(jsonPath("$.email.decisionEmail").value(true));
        verify(mail).send(any());
    }

    @Test
    @DisplayName("TC-9.2 A conditional offer without a condition is refused")
    void conditionRequired() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "CONDITIONAL_OFFER", "")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Enter the condition of the conditional offer."));
        mvc.perform(get(URL + "/" + id).with(asStaff())).andExpect(jsonPath("$.status").value("SUBMITTED"));
        verify(mail, never()).send(any());
    }

    @Test
    @DisplayName("TC-9.3 A conditional offer keeps its condition and the email includes it")
    void conditionalOffer() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "CONDITIONAL_OFFER", "Pass the English test")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.condition").value("Pass the English test"))
                .andExpect(jsonPath("$.email.body").value(containsString("Pass the English test")));
    }

    @Test
    @DisplayName("TC-9.4 An earlier decision can be changed, e.g. Waitlisted to Accepted")
    void changeDecision() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "WAITLISTED", null).andExpect(status().isOk());
        recordDecision(id, "ACCEPTED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.application.decisionLog[2].oldStatus").value("WAITLISTED"));
    }

    @Test
    @DisplayName("TC-9.5 If the email fails, the status stays saved and staff are told")
    void emailFails() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        when(mail.send(any())).thenThrow(new IllegalStateException("Mail server not reachable"));

        recordDecision(id, "REJECTED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("REJECTED"))
                .andExpect(jsonPath("$.email.status").value("FAILED"))
                .andExpect(jsonPath("$.email.failureReason").value("Mail server not reachable"));
        mvc.perform(get(URL + "/" + id).with(asStaff())).andExpect(jsonPath("$.status").value("REJECTED"));
    }

    @Test
    @DisplayName("TC-9.8 A very long mail error is shortened and stored; the status stays saved")
    void longEmailFailure() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        when(mail.send(any())).thenThrow(new IllegalStateException("x".repeat(1000) + "\r\n" + "y".repeat(1000)));

        String body = recordDecision(id, "REJECTED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("REJECTED"))
                .andExpect(jsonPath("$.email.status").value("FAILED"))
                .andReturn().getResponse().getContentAsString();
        String reason = json.readTree(body).path("email").path("failureReason").asText();
        assertThat(reason).hasSize(EmailMessage.MAX_FAILURE_REASON).startsWith("xxx").endsWith("…")
                .doesNotContain("\r", "\n");
        mvc.perform(get(URL + "/" + id).with(asStaff()))
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decisionLog.length()").value(2));
        mvc.perform(get("/api/staff/emails").with(asStaff()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("FAILED"));
    }

    @Test
    @DisplayName("TC-9.9 A change based on an out-of-date copy of the application is refused (optimistic locking)")
    void staleCopyIsRefused() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        Application stale = applications.findById(id).orElseThrow(); // loaded before the staff decision

        recordDecision(id, "UNDER_REVIEW", null).andExpect(status().isOk());

        stale.setDetails("+380 00 000 0000", "Somewhere else", "Other school", 2025, 9.0);
        assertThatThrownBy(() -> applications.save(stale))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        mvc.perform(get(URL + "/" + id).with(asStaff()))
                .andExpect(jsonPath("$.status").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.address").value("Kyiv, Ukraine"));
    }

    @Test
    @DisplayName("TC-9.12 A change saved by someone else during a staff request gives 409 with a message, not 500")
    void concurrentChangeGives409() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        when(sis.sendAcceptedApplicant(any())).thenReturn(false);
        recordDecision(id, "ACCEPTED", null).andExpect(status().isOk());

        // While the retry is running, another request changes and commits the same application.
        TransactionTemplate other = new TransactionTemplate(tx.getTransactionManager());
        other.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        when(sis.sendAcceptedApplicant(any())).thenAnswer(call -> {
            other.executeWithoutResult(s -> applications.findById(id).orElseThrow()
                    .setDetails("+380 00 000 0000", "Somewhere else", "Other school", 2025, 9.0));
            return true;
        });
        mvc.perform(post(URL + "/" + id + "/sis-transfer").with(asStaff()).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("Someone else changed this application")));
        mvc.perform(get(URL + "/" + id).with(asStaff()))
                .andExpect(jsonPath("$.address").value("Somewhere else"));
    }

    @Test
    @DisplayName("TC-9.10 An unknown status gives 400; Submitted or Withdrawn set by staff gives 409; bad JSON gives 400")
    void invalidStatusValues() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "BOGUS", null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Some of the values are not in the expected format."));
        for (String status : new String[] {"WITHDRAWN", "SUBMITTED"}) {
            recordDecision(id, status, null)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Staff cannot set the status " + status + "."));
        }
        mvc.perform(post(URL + "/" + id + "/status").with(asStaff()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Some of the values are not in the expected format."));
        postJson(URL + "/" + id + "/status", Map.of(), asStaff())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.status").value("Choose a status."));

        mvc.perform(get(URL + "/" + id).with(asStaff()))
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.decisionLog.length()").value(1));
        verify(mail, never()).send(any());
    }

    @Test
    @DisplayName("TC-9.11 A decision on a withdrawn application is refused and no email is sent")
    void decisionOnWithdrawn() throws Exception {
        String applicant = newApplicant();
        long id = submitApplication(applicant, openProgram());
        mvc.perform(post("/api/applicant/application/withdraw").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isOk());

        recordDecision(id, "ACCEPTED", null)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The application was withdrawn and is closed."));
        mvc.perform(get(URL + "/" + id).with(asStaff()))
                .andExpect(jsonPath("$.status").value("WITHDRAWN"))
                .andExpect(jsonPath("$.decisionLog.length()").value(2));
        verify(mail, never()).send(any());
        verify(sis, never()).sendAcceptedApplicant(any());
    }

    @Test
    @DisplayName("TC-9.6 Enrolled can only follow an admission")
    void enrolledAfterAdmission() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "ENROLLED", null).andExpect(status().isConflict());
        recordDecision(id, "ACCEPTED", null).andExpect(status().isOk());
        recordDecision(id, "ENROLLED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.stage").value("ENROLLED"));
    }

    // ---- UC-15 Transfer Accepted Applicant to SIS ----

    @Test
    @DisplayName("TC-15.1 Accepting an applicant passes them to the SIS and marks the transfer done")
    void sisTransfer() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "ACCEPTED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.sisTransferDone").value(true))
                .andExpect(jsonPath("$.sisWarning").doesNotExist());
        verify(sis).sendAcceptedApplicant(any());
    }

    @Test
    @DisplayName("TC-15.2 If the SIS cannot be reached, the applicant stays Accepted, transfer pending, with a warning")
    void sisDown() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        when(sis.sendAcceptedApplicant(any())).thenThrow(new IllegalStateException("connection refused"));

        recordDecision(id, "ACCEPTED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.application.sisTransferDone").value(false))
                .andExpect(jsonPath("$.sisWarning").value(containsString("pending")));
    }

    @Test
    @DisplayName("TC-15.4 A pending transfer can be retried without changing the status or emailing again")
    void sisRetry() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        when(sis.sendAcceptedApplicant(any())).thenReturn(false);
        recordDecision(id, "ACCEPTED", null).andExpect(jsonPath("$.application.sisTransferDone").value(false));

        when(sis.sendAcceptedApplicant(any())).thenReturn(true);
        postJson(URL + "/" + id + "/sis-transfer", Map.of(), asStaff())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.application.sisTransferDone").value(true))
                .andExpect(jsonPath("$.sisWarning").doesNotExist());
        verify(mail).send(any()); // only the decision email, nothing for the retry

        postJson(URL + "/" + id + "/sis-transfer", Map.of(), asStaff())
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("TC-15.5 A conditional offer that goes straight to Enrolled is passed to the SIS")
    void sisOnEnrolledFromConditional() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "CONDITIONAL_OFFER", "Final certificate").andExpect(status().isOk());
        verify(sis, never()).sendAcceptedApplicant(any());
        recordDecision(id, "ENROLLED", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.sisTransferDone").value(true));
        verify(sis).sendAcceptedApplicant(any());
    }

    @Test
    @DisplayName("TC-15.3 Statuses other than Accepted are not sent to the SIS")
    void noTransferForOtherStatuses() throws Exception {
        long id = submitApplication(newApplicant(), openProgram());
        recordDecision(id, "WAITLISTED", null).andExpect(status().isOk());
        verify(sis, never()).sendAcceptedApplicant(any());
    }
}
