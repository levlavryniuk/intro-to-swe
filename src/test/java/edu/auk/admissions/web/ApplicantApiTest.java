package edu.auk.admissions.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.auk.admissions.domain.Document;
import edu.auk.admissions.domain.DocumentType;
import edu.auk.admissions.domain.Program;
import edu.auk.admissions.repository.ApplicationRepository;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;

/** UC-3 Submit Application, UC-4 Edit, UC-5 Withdraw and UC-6 Track Application Status. */
class ApplicantApiTest extends ApiTestBase {

    private static final String URL = "/api/applicant/application";

    @Autowired
    ApplicationRepository applications;
    @Autowired
    TransactionTemplate tx;

    private static MockMultipartFile pdfNamed(String field, String fileName) {
        return new MockMultipartFile(field, fileName, "application/pdf", "%PDF-1.4 test".getBytes());
    }

    /** Name on disk of each document of an application. */
    private List<String> storagePaths(long applicationId) {
        return tx.execute(s -> applications.findById(applicationId).orElseThrow().getDocuments().stream()
                .map(Document::getStoragePath).toList());
    }

    // ---- UC-3 Submit Application ----

    @Test
    @DisplayName("TC-3.1 Complete application with three PDFs is saved as Submitted with a first log entry")
    void submit() throws Exception {
        String applicant = newApplicant();
        Program program = openProgram();

        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", program.getId().toString())
                        .with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.application.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.application.program.name").value(program.getName()))
                .andExpect(jsonPath("$.application.documents.length()").value(3))
                .andExpect(jsonPath("$.application.decisionLog.length()").value(1))
                .andExpect(jsonPath("$.application.decisionLog[0].oldStatus").doesNotExist())
                .andExpect(jsonPath("$.application.decisionLog[0].newStatus").value("SUBMITTED"))
                .andExpect(jsonPath("$.application.canEdit").value(true));
    }

    @Test
    @DisplayName("TC-3.2 An applicant cannot submit a second application")
    void onlyOne() throws Exception {
        String applicant = newApplicant();
        Program program = openProgram();
        submitApplication(applicant, program);

        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("already have an application")));
    }

    @Test
    @DisplayName("TC-3.3 Applying after the program deadline is refused")
    void closedProgram() throws Exception {
        Program closed = programs.add(uniqueName("Closed program"), LocalDate.now().minusDays(1));
        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", closed.getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("closed")));
    }

    @Test
    @DisplayName("TC-3.4 A file that is not a PDF is rejected with a message")
    void notAPdf() throws Exception {
        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(notPdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The proof of identity must be a PDF file."));
    }

    @Test
    @DisplayName("TC-3.5 A file over 15 MB is rejected with a message")
    void tooLarge() throws Exception {
        byte[] big = new byte[15 * 1024 * 1024 + 1];
        System.arraycopy("%PDF-".getBytes(), 0, big, 0, 5);
        mvc.perform(applicationForm(URL)
                        .file(new MockMultipartFile("transcript", "scan.pdf", "application/pdf", big))
                        .file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("The academic transcript is larger than 15 MB."));
    }

    @Test
    @DisplayName("TC-3.6 The application is not saved while a document is missing")
    void missingDocument() throws Exception {
        String applicant = newApplicant();
        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Upload the motivation essay."));
        mvc.perform(get(URL).with(asApplicant(applicant))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("TC-3.7 Empty or invalid fields are reported per field")
    void invalidFields() throws Exception {
        mvc.perform(applicationForm(URL, "phone", "", "graduationYear", "1900")
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.phone").value("Enter your phone number."))
                .andExpect(jsonPath("$.fieldErrors.graduationYear").exists());
    }

    @Test
    @DisplayName("TC-3.9 An address of 300 characters, as the form allows, is saved in full; 301 is refused")
    void longAddress() throws Exception {
        String applicant = newApplicant();
        String address = "Kyiv, " + "a".repeat(294);
        mvc.perform(applicationForm(URL, "address", address)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.application.address").value(address));
        mvc.perform(applicationForm(URL, "address", address + "x").with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.address").exists());
    }

    @Test
    @DisplayName("TC-3.10 A PDF of exactly 15 MB is accepted")
    void exactly15Mb() throws Exception {
        byte[] max = new byte[(int) Document.MAX_SIZE_BYTES];
        System.arraycopy("%PDF-".getBytes(), 0, max, 0, 5);
        mvc.perform(applicationForm(URL)
                        .file(new MockMultipartFile("transcript", "scan.pdf", "application/pdf", max))
                        .file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.application.documents[?(@.type=='TRANSCRIPT')].sizeBytes")
                        .value((int) Document.MAX_SIZE_BYTES));
    }

    @Test
    @DisplayName("TC-3.11 An empty (0-byte) file counts as missing and is refused with a message")
    void emptyFile() throws Exception {
        String applicant = newApplicant();
        mvc.perform(applicationForm(URL)
                        .file(new MockMultipartFile("transcript", "empty.pdf", "application/pdf", new byte[0]))
                        .file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Upload the academic transcript."));
        mvc.perform(get(URL).with(asApplicant(applicant))).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("TC-3.12 Folder parts of an uploaded file name are dropped; the file is stored under a random name")
    void fileNameWithPath() throws Exception {
        String body = mvc.perform(applicationForm(URL)
                        .file(pdfNamed("transcript", "..\\..\\evil.pdf"))
                        .file(pdfNamed("proofOfIdentity", "/etc/x.pdf"))
                        .file(pdfNamed("motivationEssay", "C:\\scans\\..\\essay.pdf"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.application.documents[?(@.type=='TRANSCRIPT')].fileName").value("evil.pdf"))
                .andExpect(jsonPath("$.application.documents[?(@.type=='PROOF_OF_IDENTITY')].fileName").value("x.pdf"))
                .andExpect(jsonPath("$.application.documents[?(@.type=='MOTIVATION_ESSAY')].fileName").value("essay.pdf"))
                .andReturn().getResponse().getContentAsString();
        long id = json.readTree(body).path("application").path("id").asLong();
        assertThat(storagePaths(id)).hasSize(3)
                .allSatisfy(path -> assertThat(path).matches("[0-9a-f-]{36}\\.pdf"));
    }

    @Test
    @DisplayName("TC-3.13 A file name longer than 255 characters is accepted and shortened, keeping .pdf")
    void longFileName() throws Exception {
        String longName = "scan-" + "x".repeat(291) + ".pdf"; // 300 characters
        String body = mvc.perform(applicationForm(URL)
                        .file(pdfNamed("transcript", longName)).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", openProgram().getId().toString())
                        .with(asApplicant(newApplicant())).with(csrf()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String stored = null;
        for (var document : json.readTree(body).path("application").path("documents")) {
            if (document.path("type").asText().equals(DocumentType.TRANSCRIPT.name())) {
                stored = document.path("fileName").asText();
            }
        }
        assertThat(stored).hasSize(Document.MAX_FILE_NAME).startsWith("scan-xxx").endsWith(".pdf");
    }

    // ---- UC-4 Edit Application ----

    @Test
    @DisplayName("TC-4.1 While Submitted, the applicant can change fields and replace a document")
    void edit() throws Exception {
        String applicant = newApplicant();
        submitApplication(applicant, openProgram());

        mvc.perform(applicationForm(URL + "/edit", "lastSchool", "Lviv Gymnasium")
                        .file(new MockMultipartFile("motivationEssay", "essay-v2.pdf", "application/pdf",
                                "%PDF-1.4 new essay".getBytes()))
                        .with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.lastSchool").value("Lviv Gymnasium"))
                .andExpect(jsonPath("$.application.documents.length()").value(3))
                .andExpect(jsonPath("$.application.documents[?(@.type=='MOTIVATION_ESSAY')].fileName").value("essay-v2.pdf"));
    }

    @Test
    @DisplayName("TC-4.2 Editing is refused once review has started")
    void editAfterReview() throws Exception {
        String applicant = newApplicant();
        long id = submitApplication(applicant, openProgram());
        recordDecision(id, "UNDER_REVIEW", null).andExpect(status().isOk());

        mvc.perform(applicationForm(URL + "/edit").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("only be edited while its status is Submitted")));
    }

    @Test
    @DisplayName("TC-4.3 Editing is refused after the program deadline")
    void editAfterDeadline() throws Exception {
        String applicant = newApplicant();
        Program program = openProgram();
        submitApplication(applicant, program);
        programs.setDeadline(program.getId(), LocalDate.now().minusDays(1));

        mvc.perform(applicationForm(URL + "/edit").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("deadline")));
    }

    @Test
    @DisplayName("TC-4.4 An edit that empties a required field is refused and nothing changes")
    void editInvalid() throws Exception {
        String applicant = newApplicant();
        submitApplication(applicant, openProgram());

        mvc.perform(applicationForm(URL + "/edit", "address", " ").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.address").exists());
        mvc.perform(get(URL).with(asApplicant(applicant)))
                .andExpect(jsonPath("$.application.address").value("Kyiv, Ukraine"));
    }

    @Test
    @DisplayName("TC-4.5 A replacement that is not a PDF is rejected and the old file stays")
    void editBadFile() throws Exception {
        String applicant = newApplicant();
        submitApplication(applicant, openProgram());

        mvc.perform(applicationForm(URL + "/edit").file(notPdf("transcript")).with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict());
        mvc.perform(get(URL).with(asApplicant(applicant)))
                .andExpect(jsonPath("$.application.documents[?(@.type=='TRANSCRIPT')].fileName").value("transcript.pdf"));
    }

    // ---- UC-5 Withdraw Application ----

    @Test
    @DisplayName("TC-5.1 Withdraw sets Withdrawn, logs the applicant, and the application can no longer be edited")
    void withdraw() throws Exception {
        String applicant = newApplicant();
        submitApplication(applicant, openProgram());

        mvc.perform(post(URL + "/withdraw").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("WITHDRAWN"))
                .andExpect(jsonPath("$.application.stage").value("CLOSED"))
                .andExpect(jsonPath("$.application.decisionLog[1].changedBy").value(containsString("Applicant")))
                .andExpect(jsonPath("$.application.canEdit").value(false))
                .andExpect(jsonPath("$.application.canWithdraw").value(false));

        mvc.perform(applicationForm(URL + "/edit").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("TC-5.3 Withdraw is refused after a decision")
    void withdrawAfterDecision() throws Exception {
        String applicant = newApplicant();
        long id = submitApplication(applicant, openProgram());
        recordDecision(id, "WAITLISTED", null).andExpect(status().isOk());

        mvc.perform(post(URL + "/withdraw").with(asApplicant(applicant)).with(csrf()))
                .andExpect(status().isConflict());
    }

    // ---- UC-6 Track Application Status ----

    @Test
    @DisplayName("TC-6.1 Without an application the page invites the applicant to apply")
    void noApplication() throws Exception {
        mvc.perform(get(URL).with(asApplicant(newApplicant())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("You have not submitted an application yet."));
    }

    @Test
    @DisplayName("TC-6.2/6.3 Status, offer condition and decision emails are shown")
    void trackStatus() throws Exception {
        String applicant = newApplicant();
        long id = submitApplication(applicant, openProgram());
        recordDecision(id, "CONDITIONAL_OFFER", "Send the final certificate by August 1").andExpect(status().isOk());

        mvc.perform(get(URL).with(asApplicant(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.application.status").value("CONDITIONAL_OFFER"))
                .andExpect(jsonPath("$.application.condition").value("Send the final certificate by August 1"))
                .andExpect(jsonPath("$.decisionEmails.length()").value(1))
                .andExpect(jsonPath("$.decisionEmails[0].body").value(containsString("Conditional offer")))
                .andExpect(jsonPath("$.decisionEmails[0].body").value(containsString("August 1")));
    }

    @Test
    @DisplayName("TC-6.4 The applicant sees the decision email but not the internal reason sending failed")
    void noFailureReasonForApplicant() throws Exception {
        String applicant = newApplicant();
        long id = submitApplication(applicant, openProgram());
        when(mail.send(any())).thenThrow(new IllegalStateException("SMTP smtp.internal.auk:25 refused: 550 mailbox"));
        recordDecision(id, "UNDER_REVIEW", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email.failureReason").value(containsString("smtp.internal.auk")));

        mvc.perform(get(URL).with(asApplicant(applicant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.decisionEmails.length()").value(1))
                .andExpect(jsonPath("$.decisionEmails[0].subject").exists())
                .andExpect(jsonPath("$.decisionEmails[0].body").value(containsString("Under review")))
                .andExpect(jsonPath("$.decisionEmails[0].failureReason").doesNotExist())
                .andExpect(content().string(not(containsString("smtp.internal.auk"))));
    }

    // ---- Access control (NFR-01) ----

    @Test
    @DisplayName("TC-A.3 Staff cannot use the applicant pages")
    void staffCannotApply() throws Exception {
        mvc.perform(get(URL).with(asStaff())).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("TC-A.4 Requests without the CSRF token are refused")
    void csrfRequired() throws Exception {
        String applicant = newApplicant();
        submitApplication(applicant, openProgram());
        mvc.perform(post(URL + "/withdraw").with(asApplicant(applicant))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(asApplicant(applicant))).andExpect(jsonPath("$.application.status").value("SUBMITTED"));
    }

    @Test
    @DisplayName("TC-A.5 (API) Each applicant gets only their own application; one without an application gets 404")
    void eachApplicantSeesOwnApplication() throws Exception {
        String a = newApplicant();
        String b = newApplicant();
        String c = newApplicant();
        Program programA = openProgram();
        Program programB = openProgram();
        long idA = submitApplication(a, programA);
        long idB = submitApplication(b, programB);

        mvc.perform(get(URL).with(asApplicant(a)))
                .andExpect(jsonPath("$.application.id").value(idA))
                .andExpect(jsonPath("$.application.applicantEmail").value(a))
                .andExpect(jsonPath("$.application.program.name").value(programA.getName()));
        mvc.perform(get(URL).with(asApplicant(b)))
                .andExpect(jsonPath("$.application.id").value(idB))
                .andExpect(jsonPath("$.application.applicantEmail").value(b))
                .andExpect(jsonPath("$.application.program.name").value(programB.getName()));

        mvc.perform(get(URL).with(asApplicant(c))).andExpect(status().isNotFound());
        mvc.perform(applicationForm(URL + "/edit").with(asApplicant(c)).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post(URL + "/withdraw").with(asApplicant(c)).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(get(URL).with(asApplicant(a))).andExpect(jsonPath("$.application.status").value("SUBMITTED"));
        mvc.perform(get(URL).with(asApplicant(b))).andExpect(jsonPath("$.application.status").value("SUBMITTED"));
    }

    @Test
    @DisplayName("TC-S.6 A multipart submit without a CSRF token, or with a wrong one, is refused and nothing is saved")
    void submitNeedsCsrf() throws Exception {
        String applicant = newApplicant();
        Program program = openProgram();
        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", program.getId().toString())
                        .with(asApplicant(applicant)))
                .andExpect(status().isForbidden());
        mvc.perform(applicationForm(URL)
                        .file(pdf("transcript")).file(pdf("proofOfIdentity")).file(pdf("motivationEssay"))
                        .param("programId", program.getId().toString())
                        .with(asApplicant(applicant)).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(asApplicant(applicant))).andExpect(status().isNotFound());
    }
}
