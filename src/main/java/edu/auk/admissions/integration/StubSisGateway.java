package edu.auk.admissions.integration;

import edu.auk.admissions.domain.Application;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Stand-in for the SIS (Team 5) when it is not running: logs the transfer (app.sis.mode=stub, the default).
 * Set app.sis.available=false to see how the module behaves when the SIS cannot be reached.
 * {@link HttpSisGateway} is the real connection (app.sis.mode=http).
 */
@Component
@ConditionalOnProperty(name = "app.sis.mode", havingValue = "stub", matchIfMissing = true)
public class StubSisGateway implements SisGateway {

    private static final Logger log = LoggerFactory.getLogger(StubSisGateway.class);

    private final boolean available;

    public StubSisGateway(@Value("${app.sis.available:true}") boolean available) {
        this.available = available;
    }

    @Override
    public boolean sendAcceptedApplicant(Application app) {
        if (!available) {
            log.warn("SIS not reachable; application {} stays pending transfer", app.getId());
            return false;
        }
        // Ids only: names and email addresses do not belong in INFO logs.
        log.info("SIS transfer: application={} applicant user={} program={} status={}",
                app.getId(), app.getApplicant().getId(), app.getProgram().getId(), app.getStatus());
        return true;
    }
}
