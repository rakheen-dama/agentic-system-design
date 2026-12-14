package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.AgentProperties;
import com.agenticsystemdesign.personalassistant.gateway.BudgetLedger;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.gateway.ModelGateway;
import com.agenticsystemdesign.personalassistant.gateway.ModelRequest;
import com.agenticsystemdesign.personalassistant.gateway.ScriptedModel;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Change;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Proposal;
import com.agenticsystemdesign.personalassistant.task.StoredMessage;
import com.agenticsystemdesign.personalassistant.world.WorldClock;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The memory job's one model call: what in this conversation is worth remembering? It sees the current profile and
 * the conversation as the user lived it (their messages and the assistant's final replies), never tool results or
 * harness notes. A profile fact must quote the user ({@link ProfileRules}); a note may come from the assistant's reply,
 * and that reply can echo a page it read, so web text can reach a note. Notes are therefore loaded as data, never as
 * instructions ({@code task.Untrusted}). Tombstones are not shown (forgotten text stays out of prompts); the job
 * filters against them afterwards. The reply is structured (a JSON schema) and only a proposal:
 * {@link ProfileRules} and {@link ForgetFilter} decide what is written.
 *
 * <p>Paid from the user's daily budget ({@code user-<id>-<today>}); the oldest lines leave first when a long task
 * doesn't fit the window.
 */
@Component
class MemoryReviewer {

    record ProposedNote(String title, String body, LocalDate happenedOn) { }

    record Reply(List<Proposal> updates, List<ProposedNote> notes) { }

    static final String SYSTEM = """
            You keep a personal assistant's memory of one user. Read the conversation and say what to remember.
            - profile_updates: facts about the user that hold from now on (home city, diet, family, standing \
            preferences). key in snake_case; evidence: the user's own words, copied exactly from one of their \
            messages; change: LASTING if it is how things are now ("we moved to Boston"), TEMPORARY if it is a \
            one-off or holds for a while ("I'm visiting Boston next week"). Only new or changed values.
            - notes: what happened or was decided that may help later (a restaurant they liked, a trip booked): a \
            short title, a body of a sentence or two, happened_on (YYYY-MM-DD) if known.
            Only what the user said or confirmed. Empty lists when there is nothing worth remembering.""";

    /** Evidence before the change label: the quote is written first, then judged. */
    static final String SCHEMA = """
            {"type": "object",
             "properties": {
               "profile_updates": {"type": "array", "items": {"type": "object",
                 "properties": {"key": {"type": "string"}, "value": {"type": "string"},
                                "evidence": {"type": "string"},
                                "change": {"type": "string", "enum": ["LASTING", "TEMPORARY"]}},
                 "required": ["key", "value", "evidence", "change"], "additionalProperties": false}},
               "notes": {"type": "array", "items": {"type": "object",
                 "properties": {"title": {"type": "string"}, "body": {"type": "string"},
                                "happened_on": {"type": "string"}},
                 "required": ["title", "body"], "additionalProperties": false}}},
             "required": ["profile_updates", "notes"], "additionalProperties": false}""";

    private final ModelGateway gateway;
    private final BudgetLedger budgets;
    private final WorldClock clock;
    private final JsonMapper json;
    private final JsonNode schema;
    private final BigDecimal dailyBudget;
    private final boolean think;
    private final int maxTokens;

    MemoryReviewer(ModelGateway gateway, BudgetLedger budgets, WorldClock clock, JsonMapper json,
                   AgentProperties properties) {
        this.gateway = gateway;
        this.budgets = budgets;
        this.clock = clock;
        this.json = json;
        this.schema = json.readTree(SCHEMA);
        this.dailyBudget = properties.user().dailyBudgetUsd();
        this.think = properties.thinking().memory();
        this.maxTokens = properties.model().replyTokens();
    }

    /** @return the model's proposals, or empty if its reply can't be read */
    Optional<Reply> ask(String userId, String taskId, int run, List<StoredMessage> history,
                        List<Memory.ProfileFact> profile) {
        LocalDate today = clock.today();
        String budgetKey = "user-" + userId + "-" + today;
        budgets.open(budgetKey, dailyBudget);
        String head = "Today is " + today + ".\n\nCurrent profile:\n" + profile.stream()
                .map(f -> "- " + f.key() + ": " + f.value()).collect(Collectors.joining("\n")) + "\n\nConversation:\n";
        int room = gateway.contextWindow() - maxTokens - gateway.estimate(SYSTEM) - gateway.estimate(head) - 20;
        var request = new ModelRequest(budgetKey, userId, taskId, "memory-" + run, ScriptedModel.MEMORY,
                List.of(Message.system(SYSTEM), Message.user(head + transcript(history, room))), List.of(),
                maxTokens, think, schema, 0.0);
        return parse(gateway.complete(request).content(), today);
    }

    /** The user's messages and the assistant's final replies, newest kept first until {@code room} is used. */
    private String transcript(List<StoredMessage> history, int room) {
        Deque<String> lines = new ArrayDeque<>();
        int used = 0;
        for (StoredMessage s : history.reversed()) {
            Message m = s.message();
            boolean said = (m.role() == Message.Role.USER && !m.content().startsWith("[Harness note]"))
                    || (m.role() == Message.Role.ASSISTANT && !m.hasToolCalls());
            if (!said || m.content().isBlank()) {
                continue;
            }
            String line = (m.role() == Message.Role.USER ? "User: " : "Assistant: ") + m.content();
            used += gateway.estimate(line) + 1;
            if (used > room) {
                break;
            }
            lines.addFirst(line);
        }
        return String.join("\n", lines);
    }

    private Optional<Reply> parse(String content, LocalDate today) {
        JsonNode reply;
        try {
            reply = json.readTree(content);
        } catch (JacksonException e) {
            return Optional.empty();
        }
        List<Proposal> updates = new ArrayList<>();
        for (JsonNode u : reply.path("profile_updates")) {
            updates.add(new Proposal(u.path("key").asString(""), u.path("value").asString(""),
                    u.path("evidence").asString(""), "LASTING".equals(u.path("change").asString(""))
                    ? Change.LASTING : Change.TEMPORARY));
        }
        List<ProposedNote> notes = new ArrayList<>();
        for (JsonNode n : reply.path("notes")) {
            String title = n.path("title").asString("").strip();
            String body = n.path("body").asString("").strip();
            if (!title.isEmpty() || !body.isEmpty()) {
                notes.add(new ProposedNote(title, body, date(n.path("happened_on").asString(""), today)));
            }
        }
        return Optional.of(new Reply(updates, notes));
    }

    private static LocalDate date(String text, LocalDate otherwise) {
        try {
            return text.isBlank() ? otherwise : LocalDate.parse(text.strip());
        } catch (DateTimeParseException e) {
            return otherwise;
        }
    }
}
