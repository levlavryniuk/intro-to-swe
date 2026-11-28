package edu.auk.admissions.security;

import edu.auk.admissions.domain.Applicant;
import edu.auk.admissions.domain.BusinessRuleException;
import edu.auk.admissions.domain.Lead;
import edu.auk.admissions.domain.StaffMember;
import edu.auk.admissions.domain.User;
import edu.auk.admissions.repository.UserRepository;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates local accounts. Applicants sign themselves up; staff accounts are created by the seeder. */
@Service
public class AccountService {

    /** Placeholder emails of Core Platform users without an email end with this; nobody may sign up with one. */
    public static final String CORE_PLACEHOLDER_DOMAIN = "core-platform.invalid";

    /** Names are cut to the length the sign-up form allows; longer emails are not valid addresses (RFC 5321). */
    static final int MAX_NAME = 200;
    static final int MAX_EMAIL = 254;

    private final UserRepository users;
    private final LocalAccountRepository accounts;
    private final PasswordEncoder passwordEncoder;

    public AccountService(UserRepository users, LocalAccountRepository accounts, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public Applicant signUpApplicant(String name, String email, String password) {
        return create(new Applicant(name.trim(), Lead.normalizeEmail(email)), password);
    }

    @Transactional
    public StaffMember createStaff(String name, String email, String password) {
        return create(new StaffMember(name.trim(), Lead.normalizeEmail(email)), password);
    }

    /**
     * The local user for someone who signed in on the Core Platform (FR-10), with the role their Core
     * role maps to (staff or applicant). New people get a user without a local password: they can only
     * come in through the Core Platform.
     * <ul>
     *   <li>Already linked by Core user id: signed in, but only while the local type still matches the
     *       Core role. A person demoted or promoted in the Core Platform is refused ({@code denied}).</li>
     *   <li>First sign-in, a local account has the same email: only a local <em>staff</em> account is
     *       linked, and only if the Core role is staff too and the account is not linked to another
     *       Core user yet. A local applicant account is never linked, because local sign-up does not
     *       check the email address: whoever registered it could otherwise read the Core user's
     *       application ({@code exists}: sign in with the local password instead). Any other mix is
     *       refused ({@code denied}).</li>
     *   <li>Otherwise a new user is made from the Core name and email.</li>
     * </ul>
     *
     * <p>Until Team 2 adds email and name to the introspection reply, a placeholder email and name are
     * used (see integration-kits/team2-core).
     *
     * @throws CoreSignInRefused when the person may not be signed in as described above
     */
    @Transactional
    public User signInFromCore(long coreUserId, boolean staff, String email, String name) {
        String platformId = "core-" + coreUserId;
        Optional<User> linked = users.findByPlatformUserId(platformId);
        if (linked.isPresent()) {
            User user = linked.get();
            if (isStaff(user) != staff) {
                throw new CoreSignInRefused(CoreSignInRefused.DENIED, "Core user " + coreUserId + " is "
                        + roleName(staff) + " in the Core Platform but local user " + user.getId() + " is "
                        + roleName(!staff));
            }
            return user;
        }
        String realEmail = usableEmail(email);
        if (realEmail != null) {
            Optional<User> sameEmail = users.findByEmailIgnoreCase(realEmail);
            if (sameEmail.isPresent()) {
                return link(sameEmail.get(), coreUserId, staff);
            }
        }
        String useEmail = realEmail != null ? realEmail : "core-user-" + coreUserId + "@" + CORE_PLACEHOLDER_DOMAIN;
        String useName = usableName(name, coreUserId);
        User user = staff ? new StaffMember(useName, useEmail) : new Applicant(useName, useEmail);
        user.setPlatformUserId(platformId);
        // Flushed here, so a clash (two first sign-ins at once) surfaces as DataIntegrityViolationException.
        return users.saveAndFlush(user);
    }

    private static User link(User user, long coreUserId, boolean staff) {
        if (isStaff(user) != staff) {
            throw new CoreSignInRefused(CoreSignInRefused.DENIED, "Core user " + coreUserId + " is "
                    + roleName(staff) + " but the local account " + user.getId() + " with the same email is "
                    + roleName(!staff));
        }
        String current = user.getPlatformUserId();
        if (current != null && !current.startsWith("local-")) {
            throw new CoreSignInRefused(CoreSignInRefused.DENIED, "Core user " + coreUserId
                    + ": the local account " + user.getId() + " with the same email is linked to " + current);
        }
        if (!staff) {
            throw new CoreSignInRefused(CoreSignInRefused.EXISTS, "Core user " + coreUserId
                    + ": the local applicant account " + user.getId() + " has the same email and is not linked");
        }
        user.setPlatformUserId("core-" + coreUserId);
        return user;
    }

    private static boolean isStaff(User user) {
        return user instanceof StaffMember;
    }

    private static String roleName(boolean staff) {
        return staff ? "staff" : "an applicant";
    }

    /** The Core email in our form, or null when there is none we can use. */
    private static String usableEmail(String email) {
        String normalized = Lead.normalizeEmail(email);
        if (normalized == null || normalized.isEmpty() || normalized.length() > MAX_EMAIL
                || normalized.indexOf('@') < 1 || isPlaceholder(normalized)) {
            return null;
        }
        return normalized;
    }

    private static String usableName(String name, long coreUserId) {
        String stripped = name == null ? "" : name.strip();
        if (stripped.isEmpty()) {
            return "Core Platform user " + coreUserId;
        }
        if (stripped.length() <= MAX_NAME) {
            return stripped;
        }
        int end = Character.isHighSurrogate(stripped.charAt(MAX_NAME - 1)) ? MAX_NAME - 1 : MAX_NAME;
        return stripped.substring(0, end).strip();
    }

    private static boolean isPlaceholder(String email) {
        return email.endsWith("@" + CORE_PLACEHOLDER_DOMAIN) || email.endsWith("." + CORE_PLACEHOLDER_DOMAIN);
    }

    private <T extends User> T create(T user, String password) {
        if (user.getEmail() != null && isPlaceholder(user.getEmail())) {
            throw new BusinessRuleException("This email address cannot be used here. Use your own email address.");
        }
        if (users.existsByEmailIgnoreCase(user.getEmail())) {
            throw new BusinessRuleException("An account with this email address already exists.");
        }
        T saved = users.save(user);
        saved.setPlatformUserId("local-" + saved.getId());
        accounts.save(new LocalAccount(saved, passwordEncoder.encode(password)));
        return saved;
    }

    /**
     * A Core Platform sign-in that is refused on purpose. {@link #code()} is the ?sso= value for the
     * sign-in page; the message (ids only, no email) is for the log.
     */
    public static class CoreSignInRefused extends RuntimeException {

        /** The person may not use Admissions with this Core account. */
        public static final String DENIED = "denied";
        /** A local applicant account has the email; sign in with its password. */
        public static final String EXISTS = "exists";

        private final String code;

        public CoreSignInRefused(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }
}
