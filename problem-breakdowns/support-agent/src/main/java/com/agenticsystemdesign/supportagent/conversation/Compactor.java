package com.agenticsystemdesign.supportagent.conversation;

import com.agenticsystemdesign.supportagent.AgentProperties;
import com.agenticsystemdesign.supportagent.cases.CaseEvent;
import com.agenticsystemdesign.supportagent.cases.CaseEventLog;
import com.agenticsystemdesign.supportagent.cases.EventType;
import com.agenticsystemdesign.supportagent.conversation.BlockWindow.Cut;
import com.agenticsystemdesign.supportagent.conversation.BlockWindow.Entry;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.CompactResult;
import com.agenticsystemdesign.supportagent.conversation.CaseActivities.TurnRef;
import com.agenticsystemdesign.supportagent.gateway.Message;
import com.agenticsystemdesign.supportagent.gateway.ModelGateway;
import com.agenticsystemdesign.supportagent.gateway.ModelRequest;
import com.agenticsystemdesign.supportagent.gateway.TokenEstimator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Folds the oldest block of history into the state record (the {@code compact} activity), at the start of a turn.
 * {@link BlockWindow} decides whether and where to cut; a compaction call writes the new record from the previous one
 * plus the folded block; a {@code context.compacted} event (record + the last seq it covers) makes it the context's
 * new starting point. A failed or unreadable compaction changes nothing: the old record and the full history stand.
 */
@Component
class Compactor {

    private static final int MAX_TOKENS = 800;

    private final ContextLoader loader;
    private final CaseEventLog log;
    private final CaseEventWriter writer;
    private final ModelGateway gateway;
    private final AgentProperties.ContextSettings settings;

    Compactor(ContextLoader loader, CaseEventLog log, CaseEventWriter writer, ModelGateway gateway,
              AgentProperties properties) {
        this.loader = loader;
        this.log = log;
        this.writer = writer;
        this.gateway = gateway;
        this.settings = properties.context();
    }

    CompactResult compact(TurnRef turn) {
        String key = "t" + turn.turn() + "/compact";
        Optional<CaseEvent> done = log.byDedupeKey(turn.caseId(), key);
        if (done.isPresent()) {
            return new CompactResult(true, done.get().payload().path("through_seq").asLong());
        }
        ContextLoader.History history = loader.history(turn.caseId());
        long previous = history.record() == null ? 0 : history.record().throughSeq();
        Optional<Cut> cut = BlockWindow.plan(history.events().stream().map(this::entry).toList(),
                settings.compactAt(), settings.trimTo());
        if (cut.isEmpty()) {
            return new CompactResult(false, previous);
        }
        List<CaseEvent> folded = history.events().subList(0, cut.get().folded());
        String block = folded.stream().map(ContextAssembler::render).filter(s -> !s.isEmpty())
                .collect(Collectors.joining("\n"));
        String input = Prompts.compactionInput(history.record() == null ? null : history.record().record().toString(),
                folded.getFirst().seq(), cut.get().throughSeq(), block);
        JsonNode record;
        try {
            var reply = gateway.complete(new ModelRequest(turn.caseId(), turn.caseId(), turn.turn(), 0, "compaction",
                    null, List.of(Message.system(Prompts.COMPACTION), Message.user(input)), List.of(), MAX_TOKENS,
                    false, writer.parse(Prompts.COMPACTION_SCHEMA), 0.0));
            record = writer.parse(reply.content());
        } catch (RuntimeException e) { // budget, window, provider, unparseable: keep the old record and the history
            return new CompactResult(false, previous);
        }
        if (!isRecord(record)) {
            return new CompactResult(false, previous);
        }
        writer.append(turn.caseId(), EventType.CONTEXT_COMPACTED, "harness", key,
                "through_seq", cut.get().throughSeq(), "record", record);
        return new CompactResult(true, cut.get().throughSeq());
    }

    private Entry entry(CaseEvent e) {
        List<String> requested = e.type() == EventType.TOOL_REQUEST ? List.of(ContextAssembler.callKey(e)) : List.of();
        List<String> answered = e.type() == EventType.TOOL_RESULT ? List.of(ContextAssembler.callKey(e)) : List.of();
        String text = ContextAssembler.render(e);
        int tokens = text.isEmpty() ? 0 : TokenEstimator.TOKENS_PER_MESSAGE + gateway.estimate(text);
        return new Entry(e.seq(), e.type(), requested, answered, tokens);
    }

    private static boolean isRecord(JsonNode node) {
        return node != null && node.isObject()
                && List.of("items_in_question", "customer_constraints", "verified_facts", "open_questions").stream()
                .allMatch(f -> node.path(f).isArray() && java.util.stream.StreamSupport
                        .stream(node.path(f).spliterator(), false).allMatch(JsonNode::isString));
    }
}
