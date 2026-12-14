package com.agenticsystemdesign.incidentinvestigationagent.intake;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import java.util.regex.Pattern;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code POST /webhooks/alerts}: the signature is checked over the raw bytes before anything is parsed; 401 if it
 * doesn't match, 400 if the alert is incomplete, 202 with the investigation id once it is saved and started.
 */
@RestController
class IntakeController {

    /** An https link with nothing Slack would read as markup ({@code <}, {@code >}, {@code |}) and no spaces. */
    private static final Pattern SOURCE_URL = Pattern.compile("https://[^\\s<>|]{1,500}");

    private final Intake intake;
    private final WebhookSecret secret;
    private final JsonMapper json;
    private final Catalog catalog;

    IntakeController(Intake intake, WebhookSecret secret, JsonMapper json, Catalog catalog) {
        this.intake = intake;
        this.secret = secret;
        this.json = json;
        this.catalog = catalog;
    }

    @PostMapping("/webhooks/alerts")
    ResponseEntity<Map<String, String>> receive(
            @RequestHeader(value = AlertSignature.HEADER, required = false) String signature,
            @RequestBody byte[] body) {
        if (!secret.verify(body, signature)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "bad signature"));
        }
        AlertPayload alert;
        try {
            alert = json.readValue(body, AlertPayload.class);
        } catch (tools.jackson.core.JacksonException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "alert is not valid JSON"));
        }
        String missing = alert.missingField();
        if (missing != null) {
            return ResponseEntity.badRequest().body(Map.of("error", "missing " + missing));
        }
        // Both end up in a Slack message: a service must be a catalog id, a source link a plain https URL.
        if (!catalog.allIds().contains(alert.service())) {
            return ResponseEntity.badRequest().body(Map.of("error", "unknown service; catalog ids: " + catalog.allIds()));
        }
        if (alert.sourceUrl() != null && !SOURCE_URL.matcher(alert.sourceUrl()).matches()) {
            return ResponseEntity.badRequest().body(Map.of("error", "source_url must be a plain https URL"));
        }
        Intake.Accepted accepted = intake.receive(alert, body);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("investigation_id", accepted.investigationId()));
    }
}
