package com.agenticsystemdesign.contextengineering.web;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ToolCall;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.CaseNote;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords.ReturnAttempt;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.policy.ReturnsPortal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Demo helpers: start clean, stand in for the customer's SMS address check, and seed an earlier case so the
 * memory demo doesn't depend on a live first session.
 */
@RestController
class DemoController {

    private final CaseRecords records;
    private final SessionStore sessions;
    private final ReturnsPortal portal;
    private final JsonMapper json;

    DemoController(CaseRecords records, SessionStore sessions, ReturnsPortal portal, JsonMapper json) {
        this.records = records;
        this.sessions = sessions;
        this.portal = portal;
        this.json = json;
    }

    @PostMapping("/demo/reset")
    Map<String, String> reset() {
        records.clearAll();
        portal.reset();
        return Map.of("reset", "sessions, transcripts, reports, return attempts, evidence and case notes cleared");
    }

    @PostMapping("/demo/customers/{id}/verify-address")
    Map<String, String> verify(@PathVariable String id) {
        portal.verifyAddress(id);
        return Map.of("verified", id);
    }

    /**
     * An earlier, finished case for customer C-1042: a refusal before the customer mentioned the damage, then the
     * damage report, then a portal attempt that failed on the unverified address. Its note is what session two
     * starts from.
     */
    @PostMapping("/demo/seed-earlier-case")
    Map<String, Object> seed() {
        String id = "s-" + UUID.randomUUID().toString().substring(0, 8);
        String customer = "C-1042";
        sessions.create(id, customer, SessionOptions.DEFAULTS);
        sessions.append(id, Message.user("Can I return my Arc 300 headphones, order A2207?").withSection("customer"));
        sessions.append(id, Message.assistant("I'm sorry: A2207 was delivered more than 30 days ago, so the standard "
                + "return window has closed and it can't be returned.").withSection("reply"));
        sessions.append(id, Message.user("They arrived broken. The left ear cup never worked.").withSection("customer"));
        records.recordReport(id, customer, "A2207", "DAMAGED_ON_ARRIVAL", "Left ear cup silent since first use.");
        ToolCall call = new ToolCall("call_seed", "start_return", json.readTree(
                "{\"order_id\":\"A2207\",\"reason\":\"faulty on arrival\"}"), "{\"order_id\":\"A2207\",\"reason\":\"faulty on arrival\"}");
        sessions.append(id, Message.assistant("", List.of(call)));
        ReturnAttempt attempt = records.recordAttempt(id, customer, "A2207", "FAILED", "RET-2",
                "Pickup address for C-1042 could not be verified. No return was created.", null);
        sessions.append(id, Message.toolResult(call, "Return attempt %d: FAILED. %s".formatted(attempt.id(),
                attempt.detail())));
        sessions.append(id, Message.assistant("Your headphones qualify under our damaged-on-arrival rule, but the "
                + "portal couldn't verify your pickup address, so no return was created yet. Please verify your "
                + "address with the SMS code and we can try again.").withSection("reply"));
        sessions.end(id);
        CaseNote note = records.saveNote(new CaseNote(0, customer, "A2207", id,
                "Return the Arc 300 headphones (A2207), which arrived with a silent left ear cup.",
                attempt.render(), "Pickup address not verified, so no return exists yet; retry once it is verified.",
                "seeded for the demo"));
        return Map.of("caseRef", id, "note", note);
    }
}
