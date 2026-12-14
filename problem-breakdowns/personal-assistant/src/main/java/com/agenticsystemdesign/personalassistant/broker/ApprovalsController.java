package com.agenticsystemdesign.personalassistant.broker;

import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The user's channel for decisions: the only way an action gets approved. The user is the verified token's
 * {@code sub}, never something the agent (or the request body) says; {@link UserDecisions} carries the decision out.
 * <ul>
 *   <li>{@code GET /approvals}: open cards (awaiting approval, or UNKNOWN);</li>
 *   <li>{@code GET /approvals/{id}};</li>
 *   <li>{@code POST /approvals/{id} {approve, bindingHash}}: 409 if the action moved on or changed; the same
 *       decision repeated is answered again (and logged once), so a client may retry;</li>
 *   <li>{@code POST /approvals/{id}/resolve {happened}}: settles an UNKNOWN action.</li>
 * </ul>
 */
@RestController
@RequestMapping("/approvals")
class ApprovalsController {

    record Decision(boolean approve, String bindingHash) { }

    record Resolution(boolean happened) { }

    private final Broker broker;
    private final UserDecisions decisions;

    ApprovalsController(Broker broker, UserDecisions decisions) {
        this.broker = broker;
        this.decisions = decisions;
    }

    @GetMapping
    List<ActionView> open(@AuthenticationPrincipal Jwt jwt) {
        return broker.open(jwt.getSubject());
    }

    @GetMapping("/{actionId}")
    ActionView get(@AuthenticationPrincipal Jwt jwt, @PathVariable String actionId) {
        return broker.get(jwt.getSubject(), actionId);
    }

    @PostMapping("/{actionId}")
    ActionView decide(@AuthenticationPrincipal Jwt jwt, @PathVariable String actionId, @RequestBody Decision decision) {
        return decisions.decide(jwt.getSubject(), actionId, decision.approve(), decision.bindingHash());
    }

    @PostMapping("/{actionId}/resolve")
    ActionView resolve(@AuthenticationPrincipal Jwt jwt, @PathVariable String actionId,
                       @RequestBody Resolution resolution) {
        return decisions.resolve(jwt.getSubject(), actionId, resolution.happened());
    }
}
