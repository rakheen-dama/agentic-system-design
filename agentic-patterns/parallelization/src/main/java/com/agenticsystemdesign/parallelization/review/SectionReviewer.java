package com.agenticsystemdesign.parallelization.review;

import com.agenticsystemdesign.parallelization.fanout.BranchFailures.UnusableAnswer;
import com.agenticsystemdesign.parallelization.gateway.Message;
import com.agenticsystemdesign.parallelization.gateway.ModelGateway;
import com.agenticsystemdesign.parallelization.gateway.ModelRequest;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse;
import com.agenticsystemdesign.parallelization.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.parallelization.review.Contract.Section;
import com.agenticsystemdesign.parallelization.review.Finding.Severity;
import com.agenticsystemdesign.parallelization.run.Run;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/**
 * The work of one branch: one model call that reads one section. It sees the preamble and its own section, nothing of
 * the others, so the branches have nothing to wait for and nothing to disagree about.
 */
public class SectionReviewer {

    private static final int MAX_OUTPUT_TOKENS = 400;

    /** Asked only to "report unfair terms", qwen3.5:4b also found two problems in each fair section (2026-12-20). */
    private static final String SYSTEM = """
            You review one section of a contract for Pellworth Teas, the customer. Look for one kind of problem only: a term that
            lets Quayside act against Pellworth's interest while Pellworth can't prevent it, or that gives Quayside a right and
            Pellworth a clearly worse one.
            A term that binds both sides equally, or that puts a duty on Quayside, is not a problem. Don't suggest improvements and
            don't mention what the section leaves out. Most sections have no problem: then return an empty list.
            For each problem give the clause number, one short sentence, and a severity.""";

    private static final String SCHEMA = """
            {"type": "object", "required": ["findings"], "properties": {"findings": {"type": "array", "items": {
              "type": "object", "required": ["clause", "problem", "severity"], "properties": {
                "clause": {"type": "string", "enum": []},
                "problem": {"type": "string"},
                "severity": {"type": "string", "enum": ["HIGH", "MEDIUM", "LOW"]}}}}}}""";

    private final JsonMapper json;

    public SectionReviewer(JsonMapper json) {
        this.json = json;
    }

    /**
     * @return the section's problems; empty when the model read it and found none
     * @throws UnusableAnswer when the reply is broken, cut off or against the schema. That is a missing review, never
     *                        an empty list
     */
    public List<Finding> review(ModelGateway gateway, Run run, String preamble, Section section) {
        return parse(gateway.complete(run, request(preamble, section)), section);
    }

    /** The purpose is the section's id: it labels the call in the trace, and a demo fault is aimed at it. */
    public ModelRequest request(String preamble, Section section) {
        JsonNode schema = json.readTree(SCHEMA);
        ArrayNode clauses = (ArrayNode) schema.at("/properties/findings/items/properties/clause/enum");
        section.clauses().forEach(clauses::add);
        return new ModelRequest(section.id(), List.of(Message.system(SYSTEM),
                Message.user("Contract: " + preamble + "\n\n" + section.markdown())),
                List.of(), MAX_OUTPUT_TOKENS, false, schema, 0.0);
    }

    private List<Finding> parse(ModelResponse reply, Section section) {
        if (reply.finishReason() == FinishReason.LENGTH) {
            throw new UnusableAnswer("cut off at " + MAX_OUTPUT_TOKENS + " tokens");
        }
        JsonNode findings = readTree(reply.content()).path("findings");
        if (!findings.isArray()) {
            throw new UnusableAnswer("it has no list of findings");
        }
        List<Finding> parsed = new ArrayList<>();
        for (JsonNode finding : findings) {
            parsed.add(finding(finding, section));
        }
        return List.copyOf(parsed);
    }

    private JsonNode readTree(String content) {
        try {
            return json.readTree(content);
        } catch (JacksonException e) {
            throw new UnusableAnswer("it isn't JSON");
        }
    }

    private static Finding finding(JsonNode finding, Section section) {
        String clause = finding.path("clause").stringValue(""); // a number or a boolean is no string
        if (!section.clauses().contains(clause)) {
            throw new UnusableAnswer("a finding names clause '" + clause + "', which isn't in this section");
        }
        String problem = finding.path("problem").stringValue("");
        if (problem.isBlank()) {
            throw new UnusableAnswer("the finding on clause " + clause + " doesn't say what the problem is");
        }
        try {
            return new Finding(clause, problem, Severity.valueOf(finding.path("severity").asString("")));
        } catch (IllegalArgumentException e) {
            throw new UnusableAnswer("the finding on clause " + clause + " has no valid severity");
        }
    }
}
