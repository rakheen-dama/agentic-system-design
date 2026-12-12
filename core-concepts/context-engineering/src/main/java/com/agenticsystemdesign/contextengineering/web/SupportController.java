package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.agent.DecisionDemo;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.CompactionStrategy;
import com.agenticsystemdesign.contextengineering.agent.SupportAgent;
import com.agenticsystemdesign.contextengineering.compaction.Compactor;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.ledger.ContextLedger;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The support agent's endpoints: open a session, talk, report damage, compact, end. */
@RestController
@RequestMapping("/support")
class SupportController {

    private final SupportAgent agent;
    private final DecisionDemo decisions;

    SupportController(SupportAgent agent, DecisionDemo decisions) {
        this.agent = agent;
        this.decisions = decisions;
    }

    record Open(String customerId, SessionOptions options) { }

    record Say(String text) { }

    record Damage(String orderId, String details) { }

    record Decide(String customerId, String orderId, String message, boolean damageReported, DecisionDemo.Mode mode) { }

    @PostMapping("/sessions")
    SupportAgent.ContextView open(@RequestBody Open body) {
        return agent.open(body.customerId(), body.options());
    }

    @PostMapping("/sessions/{id}/messages")
    SupportAgent.Reply say(@PathVariable String id, @RequestBody Say body,
                           @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        if (body.text() == null || body.text().isBlank()) {
            throw new IllegalArgumentException("text is required");
        }
        return agent.respond(runId, id, body.text());
    }

    @PostMapping("/sessions/{id}/damage-report")
    Map<String, Object> damage(@PathVariable String id, @RequestBody Damage body) {
        return agent.reportDamage(id, body.orderId(), body.details());
    }

    record ReturnForm(String orderId) { }

    /** The customer ticked "unused, in its original packaging" on the store's return form. */
    @PostMapping("/sessions/{id}/return-form")
    Map<String, Object> returnForm(@PathVariable String id, @RequestBody ReturnForm body) {
        return agent.confirmUnused(id, body.orderId());
    }

    @PostMapping("/sessions/{id}/compact")
    Compactor.Report compact(@PathVariable String id, @RequestParam CompactionStrategy strategy,
                             @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        return agent.compactNow(runId, id, strategy);
    }

    @PostMapping("/sessions/{id}/end")
    Map<String, Object> end(@PathVariable String id, @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        return agent.end(runId, id);
    }

    @GetMapping("/sessions/{id}/context")
    SupportAgent.ContextView context(@PathVariable String id) {
        return agent.view(id);
    }

    /** The active context laid out the way a chat template would, for reading. */
    @GetMapping(value = "/sessions/{id}/context/rendered", produces = MediaType.TEXT_PLAIN_VALUE)
    String rendered(@PathVariable String id) {
        return ContextLedger.render(ModelRequest.of("view", "view", agent.activeContext(id)));
    }

    @PostMapping("/decide")
    DecisionDemo.Result decide(@RequestBody Decide body, @RequestAttribute(RunInterceptor.RUN_ID) String runId) {
        return decisions.decide(runId, body.customerId(), body.orderId(), body.message(), body.damageReported(),
                body.mode() == null ? DecisionDemo.Mode.SPLIT : body.mode());
    }
}
