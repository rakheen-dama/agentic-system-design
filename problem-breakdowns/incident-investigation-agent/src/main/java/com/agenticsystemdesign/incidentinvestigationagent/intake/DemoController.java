package com.agenticsystemdesign.incidentinvestigationagent.intake;

import com.agenticsystemdesign.incidentinvestigationagent.AgentProperties;
import com.agenticsystemdesign.incidentinvestigationagent.world.SourceKind;
import com.agenticsystemdesign.incidentinvestigationagent.world.StartedIncident;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import jakarta.servlet.http.HttpServletRequest;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Demo controls, not part of the product, loopback only: start a scenario in a fresh live world (the response is the
 * alert to post, signed in {@code X-Alert-Signature}; {@code budget_usd} gives its investigation a smaller budget
 * cap, to show the hard limit), and take a source down.
 */
@RestController
class DemoController {

    /** @param realm defaults to the current live world */
    record Fault(String realm, SourceKind source, boolean down) { }

    private final World world;
    private final WorldClock clock;
    private final WebhookSecret secret;
    private final JsonMapper json;
    private final DemoBudgets budgets;
    private final BigDecimal configuredCap;

    DemoController(World world, WorldClock clock, WebhookSecret secret, JsonMapper json, DemoBudgets budgets,
                   AgentProperties properties) {
        this.world = world;
        this.clock = clock;
        this.secret = secret;
        this.json = json;
        this.budgets = budgets;
        this.configuredCap = properties.limits().budgetUsd();
    }

    @PostMapping("/demo/incidents/{scenario}/start")
    ResponseEntity<byte[]> start(@PathVariable String scenario,
                                 @RequestParam(name = "budget_usd", required = false) BigDecimal budgetUsd,
                                 HttpServletRequest request) {
        loopbackOnly(request);
        if (!world.scenarios().contains(scenario)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no scenario " + scenario);
        }
        if (budgetUsd != null && (budgetUsd.signum() <= 0 || budgetUsd.compareTo(configuredCap) > 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "budget_usd must be above 0 and at most the "
                    + "configured cap, " + configuredCap);
        }
        StartedIncident s;
        try {
            s = world.startInNewLiveRealm(scenario, clock.now());
        } catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage() + "; start again");
        }
        if (budgetUsd != null) {
            budgets.set(s.alertId(), budgetUsd);
        }
        byte[] alert = json.writeValueAsBytes(new AlertPayload(s.alertId(), s.service(), s.metric(), s.alertAt(),
                s.summary(), s.sourceUrl(), s.slackChannel()));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(AlertSignature.HEADER, secret.sign(alert)).body(alert);
    }

    @PostMapping("/demo/faults")
    ResponseEntity<Void> fault(@RequestBody Fault fault, HttpServletRequest request) {
        loopbackOnly(request);
        world.setFault(fault.realm() == null ? world.currentLiveRealm() : fault.realm(), fault.source(), fault.down());
        return ResponseEntity.noContent().build();
    }

    private static void loopbackOnly(HttpServletRequest request) {
        try {
            if (!InetAddress.getByName(request.getRemoteAddr()).isLoopbackAddress()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "demo endpoints are loopback only");
            }
        } catch (UnknownHostException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "demo endpoints are loopback only");
        }
    }
}
