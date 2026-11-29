package edu.auk.admissions.integration;

import edu.auk.admissions.domain.DeliveryStatus;
import edu.auk.admissions.domain.EmailMessage;
import edu.auk.admissions.domain.User;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Sends email to applicants who have a Core Platform account (they signed in through it) as a
 * Core Platform notification: in the platform's inbox and by the platform's email (FR-05, FR-10).
 * Leads and applicants with only a local account keep getting email through {@link MailGateway}.
 */
@Component
public class CoreNotificationGateway {

    static final String CORE_PREFIX = "core-";

    private final CorePlatformClient core;

    public CoreNotificationGateway(CorePlatformClient core) {
        this.core = core;
    }

    /**
     * Sends the message through the Core Platform if it applies; empty if the caller should use the
     * mail gateway instead. Throws {@link CorePlatformClient.CorePlatformException} if the platform refuses.
     */
    public Optional<DeliveryStatus> trySend(EmailMessage message) {
        Optional<Long> coreUserId = coreUserIdOf(message);
        if (!core.isConnected() || coreUserId.isEmpty()) {
            return Optional.empty();
        }
        core.notifyUser(coreUserId.get(), message.getSubject(), message.getBody());
        return Optional.of(DeliveryStatus.SENT);
    }

    private static Optional<Long> coreUserIdOf(EmailMessage message) {
        if (message.getApplication() == null) {
            return Optional.empty();
        }
        User applicant = message.getApplication().getApplicant();
        String id = applicant.getPlatformUserId();
        if (id == null || !id.startsWith(CORE_PREFIX)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(id.substring(CORE_PREFIX.length())));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
