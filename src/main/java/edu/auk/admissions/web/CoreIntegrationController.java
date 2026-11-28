package edu.auk.admissions.web;

import edu.auk.admissions.domain.ApplicationStatus;
import edu.auk.admissions.domain.PipelineReport;
import edu.auk.admissions.domain.Stage;
import edu.auk.admissions.integration.CorePlatformClient;
import edu.auk.admissions.integration.CorePlatformClient.CoreIdentity;
import edu.auk.admissions.integration.CorePlatformClient.CorePlatformException;
import edu.auk.admissions.service.PipelineService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the Core Platform (Team 2) calls on this module. Team 2 sets ADMISSIONS_MODULE_URL to
 * http://&lt;host&gt;:8080/api/integration, and then calls:
 * <ul>
 *   <li>GET /health - their monitoring shows Admissions as up or down;</li>
 *   <li>GET /reports?period=... - their cross-module report includes our pipeline numbers (FR-07).</li>
 * </ul>
 * These routes are not behind our own sign-in: /health is public by the contract, and /reports checks
 * the caller's Core Platform token itself (introspection), as the contract requires.
 */
@RestController
@RequestMapping("/api/integration")
public class CoreIntegrationController {

    private static final Logger log = LoggerFactory.getLogger(CoreIntegrationController.class);

    private final PipelineService pipeline;
    private final CorePlatformClient core;

    public CoreIntegrationController(PipelineService pipeline, CorePlatformClient core) {
        this.pipeline = pipeline;
        this.core = core;
    }

    @GetMapping("/health")
    Map<String, String> health() {
        return Map.of("status", "UP", "module", "admissions");
    }

    /**
     * Counts are the current totals; Admissions has no intake terms yet (Phase I scope), so the period is
     * accepted but not used to filter. Faculty reports (faculty_id) get no rows: Admissions has no courses.
     */
    @GetMapping("/reports")
    ResponseEntity<Map<String, Object>> reports(@RequestParam(required = false) String period,
                                                @RequestParam(name = "faculty_id", required = false) String facultyId,
                                                @RequestHeader(name = "Authorization", required = false) String authorization) {
        if (!core.isConnected()) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, "The Core Platform is not configured for this module.");
        }
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return error(HttpStatus.UNAUTHORIZED, "A Core Platform token is required.");
        }
        String token = authorization.substring(7).strip();
        if (token.isEmpty() || token.length() > CorePlatformClient.MAX_TOKEN_LENGTH) {
            // Not worth a call to the Core Platform.
            return error(HttpStatus.UNAUTHORIZED, "A Core Platform token is required.");
        }
        Optional<CoreIdentity> caller;
        try {
            caller = core.introspect(token);
        } catch (CorePlatformException e) {
            log.warn("Report request: token check failed: {}", e.getMessage());
            return error(HttpStatus.BAD_GATEWAY, "The Core Platform could not check the token.");
        }
        if (caller.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, "The token is not active for Admissions.");
        }
        if (!caller.get().can("reports.view")) {
            return error(HttpStatus.FORBIDDEN, "This account may not view reports.");
        }
        if (facultyId != null) {
            return ResponseEntity.ok(Map.of("rows", List.of()));
        }
        return ResponseEntity.ok(Map.of("rows", rows(pipeline.report())));
    }

    /** The overview numbers (UC-14) as the {metric, value} rows of the report contract. */
    static List<Map<String, Object>> rows(PipelineReport report) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("inquiries", report.countInquiries()));
        rows.add(row("event_registrations", report.countEventRegistrations()));
        for (Stage stage : Stage.values()) {
            rows.add(row("applications_" + stage.name().toLowerCase(Locale.ROOT), report.countByStage(stage)));
        }
        for (ApplicationStatus status : ApplicationStatus.values()) {
            rows.add(row("status_" + status.name().toLowerCase(Locale.ROOT), report.countByStatus(status)));
        }
        return rows;
    }

    private static Map<String, Object> row(String metric, long value) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("metric", metric);
        row.put("value", value);
        return row;
    }

    /** Errors in the Core Platform's own shape, {"detail": "..."}. */
    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String detail) {
        return ResponseEntity.status(status).body(Map.of("detail", detail));
    }
}
