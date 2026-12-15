package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import com.agenticsystemdesign.incidentinvestigationagent.gateway.ToolDefinition;
import com.agenticsystemdesign.incidentinvestigationagent.tools.AuthorKind;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * The tools that steer the investigation rather than read a source. The loops handle them themselves (the tool runner
 * never sees them): each saves a typed record whose citations are foreign keys to this investigation's evidence.
 * Which author kind gets which is fixed here; the read tools come from the {@code ToolCatalog}.
 */
public final class ControlTools {

    public static final String RECORD_FINDING = "record_finding";
    public static final String DELEGATE_LEADS = "delegate_leads";
    public static final String CONCLUDE = "conclude";
    public static final String REPORT_LEAD = "report_lead";
    public static final String RUN_EXPERIMENT = "run_experiment";
    public static final String GIVE_VERDICT = "give_verdict";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String EVIDENCE_IDS = """
            "evidence_ids":{"type":"array","items":{"type":"string"},"description":"quoted ids, e.g. \\"ev-7\\""}""";

    private static final ToolDefinition FINDING = tool(RECORD_FINDING,
            "Record a finding in the working summary. OBSERVED: the cited evidence shows it. SUSPECTED: a hypothesis. "
                    + "RULED_OUT: the evidence shows it is not the cause.", """
            {"type":"object","properties":{"statement":{"type":"string"},
             "kind":{"type":"string","enum":["OBSERVED","SUSPECTED","RULED_OUT"]},%s},
             "required":["statement","kind","evidence_ids"]}""".formatted(EVIDENCE_IDS));
    private static final ToolDefinition DELEGATE = tool(DELEGATE_LEADS,
            "Hand independent leads to subagents that investigate them in parallel, each in its own context. They "
                    + "return a status, a statement and evidence ids.", """
            {"type":"object","properties":{"leads":{"type":"array","items":{"type":"object","properties":{
             "question":{"type":"string"},"service":{"type":"string"},%s},"required":["question","service"]}}},
             "required":["leads"]}""".formatted(EVIDENCE_IDS));
    private static final ToolDefinition CONCLUDE_TOOL = tool(CONCLUDE,
            "Propose the cause. It is checked against the timeline and by a verifier before anyone is told.", """
            {"type":"object","properties":{
             "cause_kind":{"type":"string","enum":["DEPLOY","CONFIG_CHANGE","FLAG_CHANGE","JOB","DEPENDENCY_FAILURE",
                           "RESOURCE_EXHAUSTION","EXTERNAL"]},
             "service":{"type":"string"},"change_id":{"type":"string","description":"e.g. D-88, C-311; omit if none"},
             "statement":{"type":"string"},%s,
             "unresolved":{"type":"array","items":{"type":"string"},"description":"what is still unknown"}},
             "required":["cause_kind","service","statement","evidence_ids"]}""".formatted(EVIDENCE_IDS));
    private static final ToolDefinition REPORT = tool(REPORT_LEAD,
            "Report what you found on your lead. This ends your work.", """
            {"type":"object","properties":{"status":{"type":"string","enum":["ESTABLISHED","RULED_OUT","UNRESOLVED"]},
             "statement":{"type":"string"},%s},"required":["status","statement","evidence_ids"]}"""
                    .formatted(EVIDENCE_IDS));
    private static final ToolDefinition EXPERIMENT = tool(RUN_EXPERIMENT,
            "Replay the incident's captured request against the code before and after a change, in a sandbox with no "
                    + "network. Shows how a change could fail; only telemetry shows that it did.", """
            {"type":"object","properties":{"change_id":{"type":"string"},
             "scenario":{"type":"string","description":"an experiment in the change's repo, experiments/<name>"}},
             "required":["change_id","scenario"]}""");
    private static final ToolDefinition VERDICT = tool(GIVE_VERDICT,
            "Your verdict on the proposed cause. This ends your work.", """
            {"type":"object","properties":{"verdict":{"type":"string","enum":["SUPPORTED","CONTRADICTED","UNRESOLVED"]},
             "reason":{"type":"string"},%s},"required":["verdict","reason","evidence_ids"]}"""
                    .formatted(EVIDENCE_IDS));

    private ControlTools() { }

    public static List<ToolDefinition> forKind(AuthorKind kind) {
        return switch (kind) {
            case LEAD -> List.of(FINDING, DELEGATE, CONCLUDE_TOOL);
            case SUBAGENT -> List.of(FINDING, REPORT);
            case VERIFIER -> List.of(EXPERIMENT, VERDICT);
        };
    }

    /** Whether {@code name} is one of this kind's control tools (anything else goes to the gated tool runner). */
    public static boolean handles(AuthorKind kind, String name) {
        return forKind(kind).stream().anyMatch(t -> t.name().equals(name));
    }

    private static ToolDefinition tool(String name, String description, String schema) {
        return new ToolDefinition(name, description, JSON.readTree(schema));
    }
}
