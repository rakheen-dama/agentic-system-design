package com.agenticsystemdesign.humanintheloop.box;

import com.agenticsystemdesign.humanintheloop.action.ActionType;
import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.box.DeskRecords.RunRow;
import com.agenticsystemdesign.humanintheloop.card.Person;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps;
import com.agenticsystemdesign.humanintheloop.desk.Turn;
import com.agenticsystemdesign.humanintheloop.policy.Facts;
import com.agenticsystemdesign.humanintheloop.policy.RiskPolicy;
import com.agenticsystemdesign.humanintheloop.policy.Verdict;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validate, read the facts, judge. Every version of every proposal is made here, whether the agent, a person or a change
 * to the order made it necessary, so a person's edit can't get past a rule that the agent's proposal would meet.
 */
@Component
public class Assessor implements DeskSteps.Assess {

    private final DeskRecords records;
    private final Theatre theatre;

    Assessor(DeskRecords records, Theatre theatre) {
        this.records = records;
        this.theatre = theatre;
    }

    @Override
    public DeskSteps.Assessment assess(String runId, String proposalId, Turn.Call call) {
        try {
            ActionType action = TheatreActions.find(call.tool())
                    .orElseThrow(() -> new IllegalArgumentException("there is no tool named " + call.tool()));
            if (call.why() == null) {
                throw new IllegalArgumentException(TheatreActions.WHY + " is missing");
            }
            String why = TheatreActions.text(TheatreActions.WHY, call.why());
            Judged now = judge(runId, action, call.params());
            return new DeskSteps.Assessment(new Proposal(runId, proposalId, 1, action.name(), now.params(), now.facts(),
                    now.verdict(), why, Person.AGENT, null), null);
        } catch (IllegalArgumentException e) {
            return new DeskSteps.Assessment(null, e.getMessage());
        }
    }

    /** @throws IllegalArgumentException when a change isn't allowed, or makes no valid action */
    public Proposal edit(Proposal p, Map<String, String> changes, Person editor, String reason) {
        ActionType action = TheatreActions.find(p.action()).orElseThrow();
        if (changes.isEmpty() || !action.editable().containsAll(changes.keySet())) {
            throw new IllegalArgumentException("you can change " + String.join(", ", action.editable()) + " here");
        }
        Map<String, String> merged = new HashMap<>(p.params());
        merged.putAll(changes);
        Judged now = judge(p.runId(), action, merged);
        return p.edited(now.params(), now.facts(), now.verdict(), editor, reason);
    }

    @Override
    public Proposal reassess(Proposal p) {
        Judged now = judge(p.runId(), TheatreActions.find(p.action()).orElseThrow(), p.params());
        return p.reassessed(now.facts(), now.verdict());
    }

    private record Judged(Map<String, String> params, Facts facts, Verdict verdict) { }

    private Judged judge(String runId, ActionType action, Map<String, String> params) {
        RunRow run = records.run(runId).orElseThrow();
        Order order = theatre.order(run.orderId()).orElseThrow();
        Map<String, String> valid = valid(action, params, order);
        Facts facts = action.facts().apply(valid, order);
        return new Judged(valid, facts, RiskPolicy.judge(facts, run.mode()));
    }

    private static Map<String, String> valid(ActionType action, Map<String, String> params, Order order) {
        TreeSet<String> expected = new TreeSet<>(action.definition().parameters().path("required").valueStream()
                .map(JsonNode::asString).filter(name -> !name.equals(TheatreActions.WHY)).toList());
        if (!expected.equals(params.keySet())) {
            throw new IllegalArgumentException(action.name() + " needs exactly: " + String.join(", ", expected));
        }
        return action.validate().apply(params, order);
    }
}
