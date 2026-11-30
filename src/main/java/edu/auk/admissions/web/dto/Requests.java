package edu.auk.admissions.web.dto;

import edu.auk.admissions.domain.ApplicationStatus;
import edu.auk.admissions.domain.InterestLevel;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Request bodies. Bean Validation checks them on the server before anything is saved (NFR-06). */
public final class Requests {

    /** The longest email address that fits the database column (and the SMTP limit). */
    public static final int MAX_EMAIL = 254;

    /** BCrypt uses only the first 72 bytes of a password and Spring Security refuses longer ones. */
    public static final int MAX_PASSWORD_BYTES = 72;

    private Requests() {
    }

    public record InquiryRequest(
            @NotBlank(message = "Enter your name.") @Size(max = 200, message = "Use at most 200 characters.") String name,
            @NotBlank(message = "Enter your email address.") @Email(message = "Enter a valid email address.")
            @Size(max = MAX_EMAIL, message = "Use at most 254 characters.") String email,
            @NotNull(message = "Choose a program.") Long programId,
            @Size(max = 2000, message = "Keep the question under 2000 characters.") String question,
            boolean promotionalOptIn) {
    }

    public record RegistrationRequest(
            @NotBlank(message = "Enter your name.") @Size(max = 200, message = "Use at most 200 characters.") String name,
            @NotBlank(message = "Enter your email address.") @Email(message = "Enter a valid email address.")
            @Size(max = MAX_EMAIL, message = "Use at most 254 characters.") String email,
            boolean promotionalOptIn) {
    }

    public record SignUpRequest(
            @NotBlank(message = "Enter your name.") @Size(max = 200, message = "Use at most 200 characters.") String name,
            @NotBlank(message = "Enter your email address.") @Email(message = "Enter a valid email address.")
            @Size(max = MAX_EMAIL, message = "Use at most 254 characters.") String email,
            @NotBlank(message = "Choose a password.") @Size(min = 8, message = "Use at least 8 characters.")
            @Size(max = MAX_PASSWORD_BYTES, message = PASSWORD_TOO_LONG) String password) {

        public static final String PASSWORD_TOO_LONG = "Use at most 72 characters.";

        /** Letters outside the Latin alphabet take 2 to 4 bytes each, so 72 characters can still be too long. */
        public boolean passwordFitsBcrypt() {
            return password == null || password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES;
        }
    }

    /**
     * Fields of the application form (UC-3, UC-4). Sent as multipart form data together with the files.
     * The program is chosen only when submitting, so it is a separate parameter there.
     */
    public record ApplicationForm(
            @NotBlank(message = "Enter your phone number.") @Size(max = 40, message = "Use at most 40 characters.") String phone,
            @NotBlank(message = "Enter your address.") @Size(max = 300, message = "Use at most 300 characters.") String address,
            @NotBlank(message = "Enter the last school you attended.") @Size(max = 200, message = "Use at most 200 characters.") String lastSchool,
            @NotNull(message = "Enter your graduation year.")
            @Min(value = 1950, message = "Enter a graduation year from 1950 on.")
            @Max(value = 2100, message = "Enter a valid graduation year.") Integer graduationYear,
            @NotNull(message = "Enter your grade average.")
            @DecimalMin(value = "0.0", message = "The grade average cannot be negative.")
            @DecimalMax(value = "100.0", message = "The grade average cannot be above 100.") Double gradeAverage) {
    }

    public record InterestRequest(@NotNull(message = "Choose High, Medium or Low.") InterestLevel interest) {
    }

    public record DecisionRequest(
            @NotNull(message = "Choose a status.") ApplicationStatus status,
            @Size(max = 1000, message = "Use at most 1000 characters.") String condition) {
    }

    public record EmailRequest(
            @NotBlank(message = "Enter a subject.") @Size(max = 200, message = "Use at most 200 characters.") String subject,
            @NotBlank(message = "Enter a message.") @Size(max = 10000, message = "Use at most 10000 characters.") String body) {
    }

    public record GroupEmailRequest(
            Long programId,
            Long eventId,
            @NotBlank(message = "Enter a subject.") @Size(max = 200, message = "Use at most 200 characters.") String subject,
            @NotBlank(message = "Enter a message.") @Size(max = 10000, message = "Use at most 10000 characters.") String body) {
    }

    public record ProgramRequest(
            @NotBlank(message = "Enter the program name.") @Size(max = 200, message = "Use at most 200 characters.") String name,
            LocalDate deadline) {
    }

    public record DeadlineRequest(@NotNull(message = "Enter a date.") LocalDate deadline) {
    }

    public record EventRequest(
            @NotBlank(message = "Enter the event name.") @Size(max = 200, message = "Use at most 200 characters.") String name,
            @NotNull(message = "Enter the date and time.")
            @Future(message = "Choose a date and time in the future.") LocalDateTime startsAt,
            @Size(max = 300, message = "Keep the location under 300 characters.") String location,
            @Size(max = 500, message = "Keep the link under 500 characters.")
            @Pattern(regexp = ONLINE_LINK, message = "Enter a link that starts with http:// or https://.") String onlineLink) {

        /** Empty, or an http(s) address without spaces: a "javascript:" link could become stored XSS later. */
        public static final String ONLINE_LINK = "\\s*(?:(?i:https?)://\\S+)?\\s*";
    }
}
