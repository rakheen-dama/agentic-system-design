package com.agenticsystemdesign.llmfundamentals.policy;

import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Turn;
import com.agenticsystemdesign.llmfundamentals.conversation.ConversationView;
import com.agenticsystemdesign.llmfundamentals.gateway.Message;
import com.agenticsystemdesign.llmfundamentals.gateway.Message.Role;
import com.agenticsystemdesign.llmfundamentals.structured.Schemas;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Builds the messages for one refund question. The layout is the caching lesson:
 * <pre>
 *   [system]    instructions + the policy             stable: the same bytes on every turn  → reusable prefix
 *   [user/asst] the recent turns, word for word        grows at the end
 *   [user]      summary, recalled turn, order, question changes every request              → last
 * </pre>
 * A provider can only reuse work for an exact prefix, so anything that changes per request goes after
 * everything that doesn't. {@code cacheBuster} breaks that on purpose (a timestamp at the top), to show the cost.
 */
public class PromptAssembler {

    /** What part of the policy material the model gets. */
    public enum PolicyScope {
        /** The one version that governs the order: the design. */
        APPLICABLE,
        /** Every version: shows the stale-policy mistake. */
        ALL_VERSIONS,
        /** The whole handbook: shows what irrelevant context costs in latency. */
        HANDBOOK,
        /** Nothing: shows hallucination. */
        NONE
    }

    /**
     * The order the model writes the decision's fields in. It generates left to right and every token it has
     * written steers the next, so a decision written first is a guess the rest of the reply then defends.
     * Written last, the decision comes after the clause, the quote and the answer that compares them with
     * the order. Measured with qwen3.5:4b in the README: decision-first approved a return 72 days after
     * delivery against a 45-day window; evidence-first denied it, with thinking off both times.
     */
    public enum FieldOrder {
        EVIDENCE_FIRST(Schemas.REFUND_DECISION, INSTRUCTIONS),
        DECISION_FIRST(Schemas.REFUND_DECISION_FIRST, INSTRUCTIONS_DECISION_FIRST);

        private final JsonNode schema;
        private final String instructions;

        FieldOrder(JsonNode schema, String instructions) {
            this.schema = schema;
            this.instructions = instructions;
        }

        public JsonNode schema() {
            return schema;
        }
    }

    static final String INSTRUCTIONS = """
            You are the refund assistant of an online store. Decide the customer's refund question.
            Base the decision only on the refund policy below and the order facts in the last message.
            Reply with a JSON object, writing the fields in this order:
            - "citedClauseId": the id of the policy clause that settles the question, such as "R2-1". Empty if none does.
            - "quote": the exact words from that clause that settle it, copied verbatim in the policy's language.
            - "answer": your reply to the customer, one to three sentences, in the language the customer wrote in. \
            Compare the order facts with the clause before you answer.
            - "decision": APPROVE, DENY, or ESCALATE, following from the answer. Use ESCALATE when the policy does \
            not settle the question or information is missing.""";

    static final String INSTRUCTIONS_DECISION_FIRST = """
            You are the refund assistant of an online store. Decide the customer's refund question.
            Base the decision only on the refund policy below and the order facts in the last message.
            Reply with a JSON object:
            - "decision": APPROVE, DENY, or ESCALATE. Use ESCALATE when the policy does not settle the question \
            or information is missing.
            - "answer": your reply to the customer, one to three sentences, in the language the customer wrote in.
            - "citedClauseId": the id of the policy clause the decision rests on, such as "R2-1". Empty for ESCALATE.
            - "quote": the exact words from that clause that support the decision, copied verbatim in the policy's \
            language. Empty for ESCALATE.""";

    static final String INSTRUCTIONS_WITHOUT_POLICY = """
            You are the refund assistant of an online store. Decide the customer's refund question.
            Reply with a JSON object:
            - "decision": APPROVE, DENY, or ESCALATE.
            - "answer": your reply to the customer, one to three sentences, in the language the customer wrote in.
            - "citedClauseId": the id of the policy clause the decision rests on.
            - "quote": the exact words from that clause that support the decision.""";

    private final PolicyStore store;

    public PromptAssembler(PolicyStore store) {
        this.store = store;
    }

    public record Input(PolicyScope scope, FieldOrder fieldOrder, Policy applicable, Order order, String question,
                        ConversationView history, LocalDate today, boolean cacheBuster) { }

    public List<Message> assemble(Input in) {
        List<Message> messages = new ArrayList<>();
        messages.add(Message.system(system(in)));
        for (Turn t : in.history().recent()) {
            messages.add(t.role() == Role.USER ? Message.user(t.content()) : Message.assistant(t.content()));
        }
        messages.add(Message.user(lastMessage(in)));
        return messages;
    }

    private String system(Input in) {
        StringBuilder sb = new StringBuilder();
        if (in.cacheBuster()) {
            sb.append("Request time: ").append(Instant.now()).append("\n\n"); // changes every call: no prefix reuse
        }
        if (in.scope() == PolicyScope.NONE) {
            return sb.append(INSTRUCTIONS_WITHOUT_POLICY).toString();
        }
        sb.append(in.fieldOrder().instructions).append("\n\n");
        switch (in.scope()) {
            case APPLICABLE -> sb.append(in.applicable().render());
            case ALL_VERSIONS -> store.all().forEach(p -> sb.append(p.render()).append('\n'));
            case HANDBOOK -> sb.append(store.handbook());
            case NONE -> { }
        }
        return sb.toString();
    }

    private static String lastMessage(Input in) {
        StringBuilder sb = new StringBuilder();
        ConversationView h = in.history();
        if (h.summary() != null) {
            sb.append("## Summary of the earlier conversation (").append(h.omitted()).append(" turns)\n")
                    .append(h.summary()).append("\n\n");
        }
        if (h.recalled() != null) {
            sb.append("## Earlier message the customer may be referring to (turn ").append(h.recalled().number())
                    .append(", ").append(h.recalled().role().name().toLowerCase()).append(")\n")
                    .append(h.recalled().content()).append("\n\n");
        }
        sb.append("## Order\n").append(in.order().facts(in.today())).append("\n\n");
        sb.append("## Customer\n").append(in.question());
        return sb.toString();
    }
}
