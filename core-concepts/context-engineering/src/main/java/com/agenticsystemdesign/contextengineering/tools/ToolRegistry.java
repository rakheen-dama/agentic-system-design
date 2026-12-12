package com.agenticsystemdesign.contextengineering.tools;

import com.agenticsystemdesign.contextengineering.agent.SessionOptions;
import com.agenticsystemdesign.contextengineering.agent.SessionOptions.Definitions;
import com.agenticsystemdesign.contextengineering.gateway.ToolDefinition;
import com.agenticsystemdesign.contextengineering.memory.SessionStore;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.subagent.WarrantyInvestigator;
import com.agenticsystemdesign.contextengineering.tools.Tool.ToolException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Decides which tools a session's model may see and call. Deny by default: a tool is offered only if the session's
 * options put it in the toolset, and a call to anything else (a catalog tool that wasn't loaded, a name the model
 * made up) is refused without running, even if a handler for it exists.
 *
 * <p>The toolset is built in the same order every time. Tool definitions are part of the prompt prefix: a list
 * that is reordered or changed between calls is a different prefix, and the provider's cache can't be reused
 * past it.
 *
 * <p>Four ways to offer the catalog's 24 extra tools (the lesson's lazy tool definitions):
 * CORE leaves them out; ALL sends every definition on every call; ON_DEMAND sends a menu of names in the system
 * prompt and a {@code find_tools} tool that loads a definition into the session when the model needs it; ROUTED
 * has code load the definitions a customer message matches, before the call ({@link #route}).
 */
public class ToolRegistry {

    private final SupportTools support;
    private final Store store;
    private final SessionStore sessions;
    private final WarrantyInvestigator investigator;
    private final List<Tool> catalog = new ArrayList<>();

    public ToolRegistry(SupportTools support, Store store, SessionStore sessions, WarrantyInvestigator investigator) {
        this.support = support;
        this.store = store;
        this.sessions = sessions;
        this.investigator = investigator;
        for (JsonNode t : Store.toolCatalog()) {
            String name = t.path("name").asString();
            catalog.add(new Tool(new ToolDefinition(name, t.path("description").asString(), t.path("parameters")),
                    (args, ctx) -> "The demo store doesn't run " + name + ". It is here to show what "
                    + "tool definitions cost; tell the customer a colleague will follow up on this."));
        }
    }

    /** The tools for this session, right now (ON_DEMAND sessions gain tools as find_tools loads them). */
    public List<Tool> toolset(SessionOptions options, List<String> loadedTools) {
        List<Tool> tools = new ArrayList<>(List.of(support.listOrders()));
        if (options.tools() == SessionOptions.ToolShape.NARROW) {
            tools.addAll(List.of(support.lookupOrderNarrow(), support.getProduct(), support.getSeller(),
                    support.getWarranty(), support.checkStock(), support.searchPolicyNarrow()));
        } else {
            tools.addAll(List.of(support.lookupOrderWide(), support.searchPolicies()));
        }
        tools.addAll(List.of(support.checkEligibility(), support.startReturn(), support.portalLog(),
                support.getEvidence(), support.lookupCase(), support.searchCases()));
        if (options.investigation() == SessionOptions.Investigation.SUBAGENT) {
            tools.add(investigateWarranty());
        } else {
            tools.addAll(documentTools(store));
        }
        if (options.definitions() == Definitions.ALL) {
            tools.addAll(catalog);
        } else if (options.definitions() == Definitions.ROUTED) {
            // Loaded by route(), in the order they were loaded: earlier definitions keep their place.
            for (String name : loadedTools) {
                catalog.stream().filter(t -> t.name().equals(name)).findFirst().ifPresent(tools::add);
            }
        } else if (options.definitions() == Definitions.ON_DEMAND) {
            tools.add(findTools());
            // Loaded tools go at the end, in the order they were loaded: earlier definitions keep their place.
            for (String name : loadedTools) {
                catalog.stream().filter(t -> t.name().equals(name)).findFirst().ifPresent(tools::add);
            }
        }
        return tools;
    }

    /**
     * ROUTED: the catalog tools a customer message is about, found by code, not by the model. Word overlap between
     * the message and each tool's name and description; at least two shared words, at most three tools, best first.
     * qwen3.5:4b took ON_DEMAND's discovery step (find_tools, then the tool) in 1 of 6 runs (README); with routing
     * there is no discovery step to skip, and no extra model turn. The price: when a new tool is routed, the tool
     * list changes, and so does the prompt prefix from where tool definitions sit.
     */
    public List<String> route(String message) {
        Set<String> words = Store.words(message);
        record Scored(String name, int score, int order) { }
        List<Scored> scored = new java.util.ArrayList<>();
        for (int i = 0; i < catalog.size(); i++) {
            Tool t = catalog.get(i);
            Set<String> toolWords = new java.util.HashSet<>(Store.words(t.name().replace('_', ' ') + " "
                    + t.definition().description()));
            toolWords.retainAll(words);
            if (toolWords.size() >= 2) {
                scored.add(new Scored(t.name(), toolWords.size(), i));
            }
        }
        return scored.stream().sorted(java.util.Comparator.comparingInt(Scored::score).reversed()
                .thenComparingInt(Scored::order)).limit(3).map(Scored::name).toList();
    }

    /** For ON_DEMAND sessions: the catalog as one line of names, stable, in the system prompt. */
    public String menu() {
        // Says when to look, not just that more tools exist. Neither wording got qwen3.5:4b to call find_tools
        // (0 of 4 runs): it told the customer it had no tool for the job (README, live run).
        return "You can do more than the tools you see. Before you tell a customer you can't do something, call "
                + "find_tools to load the tool for it. Tools you can load: "
                + catalog.stream().map(Tool::name).collect(Collectors.joining(", ")) + ".";
    }

    public List<ToolDefinition> catalogDefinitions() {
        return catalog.stream().map(Tool::definition).toList();
    }

    private Tool findTools() {
        return SupportTools.read("find_tools",
                "Load the definitions of extra tools whose names or descriptions match a query, so you can call them.",
                """
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""",
                (args, ctx) -> {
                    Set<String> words = new java.util.HashSet<>(List.of(args.path("query").asString()
                            .toLowerCase(Locale.ROOT).split("[^a-z]+"))); // repeated words are fine
                    List<Tool> hits = catalog.stream().filter(t -> words.stream().anyMatch(w -> w.length() > 2
                            && (t.name() + " " + t.definition().description()).toLowerCase(Locale.ROOT).contains(w)))
                            .limit(3).toList();
                    if (hits.isEmpty()) {
                        return "No extra tool matches \"" + args.path("query").asString() + "\".";
                    }
                    Set<String> loaded = new LinkedHashSet<>(sessions.get(ctx.sessionId()).loadedTools());
                    hits.forEach(t -> loaded.add(t.name()));
                    sessions.setLoadedTools(ctx.sessionId(), List.copyOf(loaded));
                    return "Loaded: " + hits.stream().map(t -> t.name() + " (" + t.definition().description() + ")")
                            .collect(Collectors.joining("; ")) + ". You can call them now.";
                });
    }

    private Tool investigateWarranty() {
        return SupportTools.read("investigate_warranty",
                "Ask a warranty specialist a question about an order: replacement or repair options, conditions and "
                        + "regional rules. The specialist reads the warranty, seller and regional documents and "
                        + "returns a short finding with sources.",
                """
                {"type":"object","properties":{"order_id":{"type":"string"},"issue":{"type":"string"},"question":{"type":"string"}},"required":["order_id","issue","question"],"additionalProperties":false}""",
                (args, ctx) -> {
                    var order = store.order(args.path("order_id").asString())
                            .filter(o -> o.customerId().equals(ctx.customerId()))
                            .orElseThrow(() -> new ToolException("No order " + args.path("order_id").asString()
                                    + " on this customer's account"));
                    return investigator.investigate(ctx, order, args.path("issue").asString(),
                            args.path("question").asString()).forParent();
                });
    }

    /** The documents, as tools: the subagent always uses these; an INLINE session's agent gets them too. */
    public static List<Tool> documentTools(Store store) {
        Map<String, String> docs = store.documents();
        Tool list = SupportTools.read("list_documents", "List the warranty, seller and regional documents.",
                """
                {"type":"object","properties":{},"additionalProperties":false}""",
                (args, ctx) -> docs.entrySet().stream()
                        .map(e -> e.getKey() + ": " + e.getValue().lines().findFirst().orElse("").replace("# ", ""))
                        .collect(Collectors.joining("\n")));
        Tool read = SupportTools.read("read_document", "Read a whole document by its id.",
                """
                {"type":"object","properties":{"doc_id":{"type":"string","enum":["warranty-arc-2y","seller-soundline-terms","regional-exceptions"]}},"required":["doc_id"],"additionalProperties":false}""",
                (args, ctx) -> {
                    String doc = docs.get(args.path("doc_id").asString());
                    if (doc == null) {
                        throw new ToolException("No document " + args.path("doc_id").asString());
                    }
                    return doc;
                });
        return List.of(list, read);
    }
}
