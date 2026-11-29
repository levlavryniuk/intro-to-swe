package edu.auk.admissions.security;

import edu.auk.admissions.domain.User;
import edu.auk.admissions.integration.CorePlatformClient;
import edu.auk.admissions.integration.CorePlatformClient.CoreIdentity;
import edu.auk.admissions.integration.CorePlatformClient.CorePlatformException;
import edu.auk.admissions.security.AccountService.CoreSignInRefused;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Sign-in through the Core Platform (Team 2), FR-10. Team 2 sets ADMISSIONS_MODULE_WEB_URL to
 * http://&lt;host&gt;:8080/sso. When someone opens Admissions from the Core Platform portal, the
 * portal sends them here with a one-use ticket (valid 60 seconds):
 * <ol>
 *   <li>the ticket is exchanged for a token bound to Admissions (module key, server to server);</li>
 *   <li>the token is introspected to learn the Core user id and role;</li>
 *   <li>the matching local user is found or created and signed in, then sent to their page.</li>
 * </ol>
 * Only the Core roles Applicant, Staff and Administrator are let in (see {@link #localRole}); the
 * linking rules are in {@link AccountService#signInFromCore}. A refused sign-in goes back to the sign-in
 * page with ?sso=failed (Core Platform not reachable or its reply not usable), ?sso=denied (no access)
 * or ?sso=exists (a local applicant account has this email). The local sign-in stays available for
 * running the module on its own.
 */
@Controller
public class CoreSignInController {

    private static final Logger log = LoggerFactory.getLogger(CoreSignInController.class);

    private final CorePlatformClient core;
    private final AccountService accounts;
    private final SecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
    private final CsrfAuthenticationStrategy csrfRenewal;

    public CoreSignInController(CorePlatformClient core, AccountService accounts, CsrfTokenRepository csrfTokens) {
        this.core = core;
        this.accounts = accounts;
        this.csrfRenewal = new CsrfAuthenticationStrategy(csrfTokens);
        this.csrfRenewal.setRequestHandler(new CsrfTokenRequestAttributeHandler());
    }

    /**
     * The local role for a Core role: "Applicant" is an applicant, "Staff" and "Administrator" are staff
     * (case does not matter). Any other role, or none, is not let in: null.
     */
    static String localRole(String coreRole) {
        String role = coreRole == null ? "" : coreRole.strip();
        if (role.equalsIgnoreCase("Applicant")) {
            return Roles.APPLICANT;
        }
        if (role.equalsIgnoreCase("Staff") || role.equalsIgnoreCase("Administrator")) {
            return Roles.STAFF;
        }
        return null;
    }

    @GetMapping("/sso")
    String signIn(@RequestParam(name = "sso_ticket", required = false) String ticket,
                  HttpServletRequest request, HttpServletResponse response) {
        if (!core.isConnected() || ticket == null || ticket.isBlank()
                || ticket.length() > CorePlatformClient.MAX_TOKEN_LENGTH) {
            return "redirect:/login?sso=failed";
        }
        Optional<CoreIdentity> identity;
        try {
            identity = core.introspect(core.exchangeTicket(ticket.strip()));
        } catch (CorePlatformException e) {
            log.warn("Sign-in through the Core Platform failed: {}", e.getMessage());
            return "redirect:/login?sso=failed";
        }
        if (identity.isEmpty() || !identity.get().can("modules.admissions")) {
            return "redirect:/login?sso=denied";
        }
        CoreIdentity person = identity.get();
        String wanted = localRole(person.role());
        if (wanted == null) {
            log.warn("Sign-in through the Core Platform refused: core user {} has a role Admissions does not accept",
                    person.userId());
            return "redirect:/login?sso=denied";
        }
        User user;
        try {
            user = accounts.signInFromCore(person.userId(), Roles.STAFF.equals(wanted), person.email(), person.name());
        } catch (CoreSignInRefused e) {
            log.warn("Sign-in through the Core Platform refused: {}", e.getMessage());
            return "redirect:/login?sso=" + e.code();
        } catch (DataAccessException | TransactionException e) {
            // For example two first sign-ins of one person at the same moment: the second one may try again.
            log.warn("Sign-in through the Core Platform: the account of core user {} could not be saved ({})",
                    person.userId(), e.getClass().getSimpleName());
            return "redirect:/login?sso=failed";
        }

        String role = Roles.of(user);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                user.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        if (request.getSession(false) != null) {
            request.changeSessionId(); // a fresh session id after sign-in
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        // A new CSRF token after sign-in, as the form sign-in does (the old XSRF-TOKEN cookie is cleared).
        csrfRenewal.onAuthentication(authentication, request, response);
        log.info("Signed in through the Core Platform: core user {} as {} (local user {})",
                person.userId(), role, user.getId());
        return Roles.STAFF.equals(role) ? "redirect:/staff" : "redirect:/applicant";
    }
}
