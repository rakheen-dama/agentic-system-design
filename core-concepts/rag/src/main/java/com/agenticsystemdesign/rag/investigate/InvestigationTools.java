package com.agenticsystemdesign.rag.investigate;

import com.agenticsystemdesign.rag.RagProperties;
import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.access.UnknownUserException;
import com.agenticsystemdesign.rag.answer.Source;
import com.agenticsystemdesign.rag.gateway.ToolCall;
import com.agenticsystemdesign.rag.gateway.ToolDefinition;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import com.agenticsystemdesign.rag.retrieve.Passage;
import com.agenticsystemdesign.rag.retrieve.PreparedQuery;
import com.agenticsystemdesign.rag.retrieve.QueryPreparer;
import com.agenticsystemdesign.rag.retrieve.Retrieval;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The investigator's tools, deny by default: only the four registered here exist, and each call is checked in the
 * same order before anything runs.
 * <ol>
 *   <li>Is it a tool here? Are the arguments JSON, and do they match the schema? If not, the call is malformed:
 *       the model reads the problem and can fix it.</li>
 *   <li>Who is asking, <em>now</em>: the scope is re-resolved from the directory for every call, never carried
 *       from the start of the run, and no tool argument names a user.</li>
 *   <li>May this scope use the tool? A live-data tool needs its group; anyone else gets a refusal the model can
 *       read, never the data.</li>
 *   <li>Run it, file what it returned under a label, and cut the result to the size cap.</li>
 * </ol>
 * Every tool is offered to every asker, and the refusal is the model's cue to say what it couldn't check.
 */
@Component
class InvestigationTools {

    enum Status { OK, REFUSED, MALFORMED }

    /** What a call came to: the text the model reads, a line for the person, and the labels it was filed under. */
    record Result(Status status, String text, String summary, String labels) {

        static Result ok(String text, String summary, String labels) {
            return new Result(Status.OK, text, summary, labels);
        }
    }

    /** What a call runs with besides its arguments. */
    record Context(String runId, EvidenceLedger ledger, Stages stages) { }

    private record Tool(ToolDefinition definition, String requiredGroup, Function<JsonNode, String> describe,
                        Handler handler) { }

    @FunctionalInterface
    private interface Handler {
        Result run(JsonNode args, AccessScope scope, Context ctx);
    }

    private static final int DEPLOYS_SHOWN = 5;

    private final Directory directory;
    private final QueryPreparer preparer;
    private final Retrieval retrieval;
    private final InvestigationData data;
    private final SearchOptions searchOptions;
    private final int resultMaxTokens;
    private final Map<String, Tool> tools = new LinkedHashMap<>();

    InvestigationTools(Directory directory, QueryPreparer preparer, Retrieval retrieval, InvestigationData data,
                       RagProperties props) {
        this.directory = directory;
        this.preparer = preparer;
        this.retrieval = retrieval;
        this.data = data;
        this.resultMaxTokens = props.investigate().toolResultMaxTokens();
        // Snippets, not sections: a search shows where to look, read_document opens the whole thing. The asker's
        // question was already standalone, so no rewrite.
        this.searchOptions = SearchOptions.defaults(props.retrieval()).withRewrite(false).withExpandParents(false)
                .withTopK(4).withPassageBudget(Math.min(props.retrieval().passageBudgetTokens(), resultMaxTokens - 100));
        add("search_docs", "Search the internal engineering docs. Returns the best matching passages, each with a "
                        + "label like S1 to cite.", "query", null,
                args -> "Searching the docs for \"" + args.path("query").asString() + "\"…", this::searchDocs);
        add("read_document", "Read a whole document by its doc id (from a search result's doc attribute).",
                "doc_id", null, args -> "Reading " + args.path("doc_id").asString() + "…", this::readDocument);
        add("get_deploy_status", "Recent deploys of one service (ledger, billing, payments, search): tag, time, "
                        + "health check result, migration state.", "service", "engineering",
                args -> "Checking recent deploys of " + args.path("service").asString() + "…", this::deployStatus);
        add("get_payment_delivery", "Delivery record of the payment events for one invoice: the charge result, "
                        + "every delivery attempt with its error, and the current state.", "invoice_id",
                "payments-oncall",
                args -> "Checking payment delivery for " + args.path("invoice_id").asString() + "…",
                this::paymentDelivery);
    }

    List<ToolDefinition> definitions() {
        return tools.values().stream().map(Tool::definition).toList();
    }

    /** One line for the person watching, e.g. "Checking payment delivery for INV-88412…". */
    String describe(ToolCall call) {
        Tool tool = tools.get(call.name());
        // Only arguments that pass the schema reach the formatter: {"query": {}} would throw inside it and end the
        // investigation instead of going back to the model as a repair (found in review).
        boolean valid = tool != null && call.arguments() != null
                && ToolSchemaValidator.validate(tool.definition().parameters(), call.arguments()).isEmpty();
        return valid ? tool.describe().apply(call.arguments()) : "Calling " + call.name() + "…";
    }

    Result run(ToolCall call, String userId, Context ctx) {
        Tool tool = tools.get(call.name());
        if (tool == null) {
            return malformed("there is no tool called '%s'. Available: %s.".formatted(call.name(),
                    String.join(", ", tools.keySet())));
        }
        if (call.arguments() == null) {
            return malformed("the arguments for %s are not valid JSON: %s. Send a JSON object."
                    .formatted(call.name(), call.rawArguments()));
        }
        List<String> errors = ToolSchemaValidator.validate(tool.definition().parameters(), call.arguments());
        if (!errors.isEmpty()) {
            return malformed("%s was not run: %s. Fix the arguments and call it again."
                    .formatted(call.name(), String.join("; ", errors)));
        }
        AccessScope scope;
        try {
            scope = directory.scopeFor(userId);
        } catch (UnknownUserException e) {
            return refused("REFUSED: the person asking is no longer in the directory.");
        }
        if (tool.requiredGroup() != null && !scope.groups().contains(tool.requiredGroup())) {
            return refused(("REFUSED: %s needs the %s group, and the person asking isn't in it. Don't call it "
                    + "again. Say in your answer that this couldn't be checked, and that someone in %s can check it.")
                    .formatted(call.name(), tool.requiredGroup(), tool.requiredGroup()));
        }
        Result result = tool.handler().run(call.arguments(), scope, ctx);
        return new Result(result.status(), ResultLimiter.limit(result.text(), resultMaxTokens), result.summary(),
                result.labels());
    }

    private Result searchDocs(JsonNode args, AccessScope scope, Context ctx) {
        String query = args.path("query").asString();
        PreparedQuery prepared = preparer.prepare(ctx.runId(), query, List.of(), searchOptions, ctx.stages());
        ContextSet found = retrieval.retrieve(scope, prepared, searchOptions, ctx.stages());
        if (found.passages().isEmpty()) {
            return Result.ok("No passages you may read match \"" + query + "\".", "No passages found", null);
        }
        // Files only what is shown; the 60 tokens are room for the cut note ResultLimiter would otherwise add.
        EvidenceLedger.Shown shown = ctx.ledger().show(found.passages(), resultMaxTokens - 60);
        return Result.ok(shown.text(), "Found " + found.passages().stream()
                .map(p -> p.title() + " › " + p.heading()).distinct().collect(Collectors.joining("; ")),
                String.join(", ", shown.labels()));
    }

    private Result readDocument(JsonNode args, AccessScope scope, Context ctx) {
        String docId = args.path("doc_id").asString();
        return data.readDocument(scope, docId).map(doc -> {
            String text = doc.sections().stream().map(s -> "## " + s.heading() + "\n" + s.text())
                    .collect(Collectors.joining("\n\n"));
            String label = ctx.ledger().fileDocument(doc.docId(), doc.revision(), doc.title(), text);
            return Result.ok(Source.wrap("source", label, Source.attr("doc", doc.docId()) + " "
                    + Source.attr("title", doc.title()), text), "Read " + doc.title(), label);
        }).orElseGet(() -> Result.ok("No document '" + docId + "' that the person asking can read.",
                "No readable document " + docId, null));
    }

    private Result deployStatus(JsonNode args, AccessScope scope, Context ctx) {
        String service = args.path("service").asString();
        List<InvestigationData.Deploy> deploys = data.deploys(service, DEPLOYS_SHOWN);
        if (deploys.isEmpty()) {
            return Result.ok("No deploys recorded for service '" + service + "'.", "No deploys of " + service, null);
        }
        String text = deploys.stream().map(d -> "%s  %s  health=%s  migration=%s".formatted(d.tag(),
                d.deployedAt(), d.health(), d.migration())).collect(Collectors.joining("\n"));
        String label = ctx.ledger().fileData("deploys/" + service, "Deploys of " + service, text);
        return Result.ok(Source.wrap("data", label, Source.attr("source", "deploy API") + " "
                + Source.attr("service", service), "newest first:\n" + text),
                "Latest " + service + " deploy: " + deploys.getFirst().tag() + ", health " + deploys.getFirst()
                        .health(), label);
    }

    private Result paymentDelivery(JsonNode args, AccessScope scope, Context ctx) {
        String invoice = args.path("invoice_id").asString().strip();
        return data.delivery(invoice).map(d -> {
            List<String> lines = new ArrayList<>(List.of("charge: " + d.charge(), "event: " + d.event(),
                    "state: " + d.state(), "attempts (" + d.attempts().size() + "):"));
            for (JsonNode a : d.attempts()) {
                lines.add("- %s %s%s".formatted(a.path("at").asString(), a.path("status").asString(),
                        a.path("error").isString() ? ": " + a.path("error").asString() : ""));
            }
            String text = String.join("\n", lines);
            String label = ctx.ledger().fileData("payments/" + invoice, "Payment delivery " + invoice, text);
            return Result.ok(Source.wrap("data", label, Source.attr("source", "payments delivery API") + " "
                    + Source.attr("invoice", invoice), text), invoice + ": " + d.state() + " after "
                    + d.attempts().size() + " attempt(s)", label);
        }).orElseGet(() -> Result.ok("No delivery record for invoice '" + invoice + "'.",
                "No delivery record for " + invoice, null));
    }

    private void add(String name, String description, String argument, String requiredGroup,
                     Function<JsonNode, String> describe, Handler handler) {
        JsonNode schema = JsonMapper.shared().readTree("""
                {"type":"object","properties":{"%s":{"type":"string"}},"required":["%s"],"additionalProperties":false}"""
                .formatted(argument, argument));
        tools.put(name, new Tool(new ToolDefinition(name, description, schema), requiredGroup, describe, handler));
    }

    private static Result malformed(String problem) {
        return new Result(Status.MALFORMED, "ERROR: " + problem, problem, null);
    }

    private static Result refused(String reason) {
        return new Result(Status.REFUSED, reason, reason, null);
    }
}
