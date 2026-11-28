package edu.auk.admissions.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.auk.admissions.domain.Application;
import jakarta.persistence.OptimisticLockException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * Errors that MockMvc cannot produce through the real endpoints: the container's upload limit and a
 * concurrent change of the same application. A small controller throws them; the real handler answers.
 */
class ApiExceptionHandlerTest {

    @RestController
    static class ThrowingController {
        @GetMapping("/upload-too-large")
        void tooLarge() {
            throw new MaxUploadSizeExceededException(15L * 1024 * 1024);
        }

        @GetMapping("/changed-meanwhile")
        void changedMeanwhile() {
            throw new ObjectOptimisticLockingFailureException(Application.class, 1L);
        }

        @GetMapping("/changed-meanwhile-jpa")
        void changedMeanwhileJpa() {
            throw new OptimisticLockException("Row was updated or deleted by another transaction");
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("TC-S.16 A request over the upload limit gets 413 with a plain message")
    void uploadTooLarge() throws Exception {
        mvc.perform(get("/upload-too-large"))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.message").value("Each file must be a PDF of at most 15 MB."));
    }

    @Test
    @DisplayName("TC-S.17 A concurrent change of the same application gets 409 with a plain message")
    void changedMeanwhile() throws Exception {
        for (String url : new String[] {"/changed-meanwhile", "/changed-meanwhile-jpa"}) {
            mvc.perform(get(url))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message")
                            .value("Someone else changed this application at the same time. Reload and try again."));
        }
    }
}
