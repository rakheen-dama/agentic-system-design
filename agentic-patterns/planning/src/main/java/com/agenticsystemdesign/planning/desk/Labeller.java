package com.agenticsystemdesign.planning.desk;

import com.agenticsystemdesign.planning.desk.Labels.Impact;
import com.agenticsystemdesign.planning.desk.Labels.Urgency;
import com.agenticsystemdesign.planning.gateway.Message;
import com.agenticsystemdesign.planning.gateway.ModelException;
import com.agenticsystemdesign.planning.gateway.ModelGateway;
import com.agenticsystemdesign.planning.gateway.ModelRequest;
import com.agenticsystemdesign.planning.run.LimitException;
import com.agenticsystemdesign.planning.run.Run;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Asks the model how pressing a job is. A wrong label costs a job time, never its turn; no label means the middle. */
public final class Labeller {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_ANSWER_TOKENS = 120;

    private static final String SYSTEM = """
            You label jobs for the quality desk of Brackenfield Snacks, which makes snack bars. Code uses your labels to decide the order of the work.
            "if_it_waits": what goes wrong if nobody looks at this for a few days, in one short sentence.
            "urgency": NOW if it gets worse by the hour; THIS_WEEK if a day or a date is named; WHENEVER otherwise.
            "impact": SAFETY if someone could get hurt, for example by nuts in a bar that shouldn't have any; BUSINESS if a delivery or a customer is at stake; HOUSEKEEPING otherwise.
            Go by what happened, not by how loudly it is written. Answer with JSON only: {"if_it_waits": ..., "urgency": ..., "impact": ...}""";

    /** {@code if_it_waits} comes first: the reason before the decision. */
    private static final JsonNode SCHEMA = JSON.readTree("""
            {"type": "object", "properties": {"if_it_waits": {"type": "string"},
              "urgency": {"type": "string", "enum": ["NOW", "THIS_WEEK", "WHENEVER"]},
              "impact": {"type": "string", "enum": ["SAFETY", "BUSINESS", "HOUSEKEEPING"]}},
              "required": ["if_it_waits", "urgency", "impact"]}""");

    private record Answer(@JsonProperty("if_it_waits") String ifItWaits, Urgency urgency, Impact impact) { }

    private final ModelGateway gateway;

    public Labeller(ModelGateway gateway) {
        this.gateway = gateway;
    }

    public Labels label(Run run, String request) {
        Labels labels = Labels.MIDDLE;
        String why;
        try {
            Answer answer = JSON.readValue(gateway.complete(run, new ModelRequest("label",
                    List.of(Message.system(SYSTEM), Message.user("The job: " + request)), List.of(), MAX_ANSWER_TOKENS,
                    false, SCHEMA, 0.0)).content(), Answer.class);
            if (answer != null && answer.urgency() != null && answer.impact() != null) {
                labels = new Labels(answer.urgency(), answer.impact());
                why = "if it waits: " + answer.ifItWaits();
            } else {
                why = "no label in the answer, so the middle one";
            }
        } catch (ModelException | LimitException | JacksonException e) {
            why = "no label, so the middle one: " + e.getMessage();
        }
        run.record("LABEL", Map.of("urgency", labels.urgency(), "impact", labels.impact(), "why", why));
        return labels;
    }
}
