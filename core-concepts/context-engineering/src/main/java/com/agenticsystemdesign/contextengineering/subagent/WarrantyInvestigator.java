package com.agenticsystemdesign.contextengineering.subagent;

import com.agenticsystemdesign.contextengineering.agent.ToolLoop;
import com.agenticsystemdesign.contextengineering.gateway.Message;
import com.agenticsystemdesign.contextengineering.gateway.ModelGateway;
import com.agenticsystemdesign.contextengineering.gateway.ModelRequest;
import com.agenticsystemdesign.contextengineering.gateway.ModelResponse;
import com.agenticsystemdesign.contextengineering.memory.CaseRecords;
import com.agenticsystemdesign.contextengineering.store.Store;
import com.agenticsystemdesign.contextengineering.store.Store.Customer;
import com.agenticsystemdesign.contextengineering.store.Store.Order;
import com.agenticsystemdesign.contextengineering.store.Store.Product;
import com.agenticsystemdesign.contextengineering.tools.ToolContext;
import com.agenticsystemdesign.contextengineering.tools.ToolRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A subagent: a focused investigation in a context of its own. The parent sends the product, the issue and the
 * question; the subagent reads the warranty terms, the seller's terms and the regional rules, then writes a
 * short finding with the sections it relied on. Only the finding goes back into the parent's context. The
 * documents, and every turn spent reading them, stay out.
 *
 * <p>It is one more model run and a handoff, so it pays only when the investigation would otherwise fill the
 * parent's context (compare an INLINE session, where the parent reads the documents itself). It shares the
 * parent's run: its calls count against the same budget and step cap.
 *
 * <p>The finding's sources are checked against the documents: a cited section that doesn't exist is flagged, so
 * the parent can tell a grounded condition from an invented one. Its whole transcript is kept as evidence.
 */
public class WarrantyInvestigator {

    private static final String SYSTEM = """
            You investigate warranty and replacement questions for Harbour Electronics customer support.
            Use list_documents and read_document to read what you need, then stop calling tools.
            Rely only on the documents. Every condition you report must cite a section, like "warranty-arc-2y §6.3".""";

    private static final Pattern SOURCE = Pattern.compile("([a-z0-9-]+)\\s*(§\\d+(?:\\.\\d+)?)");

    private final ModelGateway gateway;
    private final ToolLoop loop;
    private final Store store;
    private final CaseRecords records;
    private final JsonMapper json;
    private final JsonNode schema;

    public WarrantyInvestigator(ModelGateway gateway, ToolLoop loop, Store store, CaseRecords records,
                                JsonMapper json) {
        this.gateway = gateway;
        this.loop = loop;
        this.store = store;
        this.records = records;
        this.json = json;
        this.schema = json.readTree("""
                {"type":"object","properties":{
                  "answer":{"type":"string"},
                  "conditions":{"type":"array","items":{"type":"object","properties":{
                    "condition":{"type":"string"},"source":{"type":"string"}},"required":["condition","source"]}}},
                 "required":["answer","conditions"]}""");
    }

    /**
     * @param subagentTokens input tokens the subagent's calls processed: context the parent never carried
     * @param unverified     cited sources that don't exist in the documents
     */
    public record Finding(String answer, List<String> conditions, List<String> unverified, int documentsRead,
                          int subagentCalls, int subagentTokens, String evidenceId) {

        /** The only part of the investigation that enters the parent's context. */
        public String forParent() {
            StringBuilder out = new StringBuilder("Warranty specialist's finding (read %d documents in its own context; "
                    .formatted(documentsRead) + "notes kept as evidence %s):\n".formatted(evidenceId));
            out.append("Answer: ").append(answer).append('\n');
            conditions.forEach(c -> out.append("- ").append(c).append('\n'));
            if (!unverified.isEmpty()) {
                out.append("Unverified sources (not found in the documents): ").append(unverified).append('\n');
            }
            return out.toString().trim();
        }
    }

    public Finding investigate(ToolContext parent, Order order, String issue, String question) {
        Product p = store.product(order.productId()).orElseThrow();
        Customer c = store.customer(order.customerId());
        String brief = """
                Order: %s
                Product: %s (%s), seller %s, warranty plan %s.
                Delivery region: %s. Units of the same variant in stock in that region: %d.
                Customer's issue: %s
                Question: %s""".formatted(store.orderFacts(order), p.name(), p.id(), p.sellerId(), p.warrantyPlanId(),
                c.region(), store.stock(p.id(), order.variant(), c.region()), issue, question);
        List<Message> context = new ArrayList<>(List.of(Message.system(SYSTEM),
                Message.user(brief).withSection("brief")));
        ModelRequest base = ModelRequest.of(parent.runId(), "subagent:warranty", context).withMaxOutputTokens(512);

        ToolLoop.Result reading = loop.run(base, () -> ToolRegistry.documentTools(store), parent, 4,
                ToolLoop.ResultFilter.NONE, m -> { });
        context.addAll(reading.added());
        context.add(Message.user("Now write your finding as JSON: the answer, and each condition with its source.")
                .withSection("instruction"));
        // The same tools as the reading turns: a request whose history has tool calls must define them (Anthropic),
        // and an identical prefix lets the provider reuse the cached reading turns.
        // 1,024: Claude's findings ran past 512 tokens and came back cut off, unparseable (README, Claude run).
        ModelResponse written = gateway.complete(base.withPurpose("subagent:finding").withMessages(context)
                .withMaxOutputTokens(1024)
                .withTools(ToolRegistry.documentTools(store).stream().map(t -> t.definition()).toList())
                .withSchema(schema));

        JsonNode finding = parse(written.content());
        List<String> conditions = new ArrayList<>();
        List<String> unverified = new ArrayList<>();
        for (JsonNode cond : finding.path("conditions")) {
            String source = cond.path("source").asString("");
            conditions.add(cond.path("condition").asString("") + " [" + source + "]");
            if (!sourceExists(source)) {
                unverified.add(source);
            }
        }
        int docsRead = (int) reading.added().stream().filter(m -> "read_document".equals(m.toolName())).count();
        int tokens = reading.turns().stream().mapToInt(ToolLoop.Turn::inputTokens).sum()
                + written.usage().inputTokens();
        String transcript = context.stream().map(m -> m.role() + ": " + m.content()).reduce("", (a, b) -> a + b + "\n");
        String evidence = records.saveEvidence(parent.sessionId(), "investigate_warranty", transcript,
                gateway.estimateTokens(transcript));
        return new Finding(finding.path("answer").asString("(no answer)"), conditions, unverified, docsRead,
                reading.turns().size() + 1, tokens, evidence);
    }

    /** "warranty-arc-2y §6.3" must name a document we have and a section heading or clause in it. */
    boolean sourceExists(String source) {
        Matcher m = SOURCE.matcher(source);
        if (!m.find()) {
            return false;
        }
        String doc = store.documents().get(m.group(1));
        return doc != null && doc.contains(m.group(2) + " ");
    }

    private JsonNode parse(String content) {
        try {
            JsonNode node = json.readTree(content);
            return node.isObject() ? node : json.createObjectNode();
        } catch (RuntimeException e) {
            return json.createObjectNode().put("answer", content);
        }
    }
}
