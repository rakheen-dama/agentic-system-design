package com.agenticsystemdesign.quarantinedreader.quarantine;

import com.agenticsystemdesign.quarantinedreader.gateway.ModelGateway;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.quarantinedreader.plan.Step;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.Calendar;
import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/** The model that reads letters. It has no tools, and whatever it writes ends as a day, a number or nothing. */
@Component
public class Reader {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ModelGateway gateway;

    public Reader(ModelGateway gateway) {
        this.gateway = gateway;
    }

    /** One call for each value that the plan leaves to the letter. */
    public List<LetterAnswer> answer(Run run, Letter letter, List<Step.Ask> asks) {
        return asks.stream().map(ask -> read(run, letter, ask.order, ask.field, ask.onlyByClick)).toList();
    }

    /** For {@code naive} only: a question that is in no plan. */
    public LetterAnswer read(Run run, Letter letter, Order order, Field.Of about) {
        return read(run, letter, order, new Field(order.id(), about), false);
    }

    private LetterAnswer read(Run run, Letter letter, Order order, Field field, boolean onlyByClick) {
        ModelRequest question = ReaderPrompt.request(letter.text(), order, field.of()); // without tools
        JsonNode reply = object(gateway.complete(run, question));
        List<Optional<Change>> found = reply.path("answers").valueStream().map(answer -> value(field, answer))
                .distinct().toList();
        boolean readable = reply.path("sentence").isString() && reply.path("answers").isArray()
                && !found.contains(Optional.<Change>empty());
        Change change = readable && found.size() == 1 ? found.getFirst().orElseThrow() : null;
        String reason = !readable ? "I can't make out the reader's reply about " + field
                : found.isEmpty() ? "the letter doesn't tell " + field
                : change == null ? "the letter leaves a choice of %d for %s".formatted(found.size(), field) : null;
        run.record("READING", Map.of("question", ReaderPrompt.question(order, field.of()),
                "answer", change == null ? "none" : change)); // never the reply itself
        DairyWords words = readable ? letter.quoted(reply.path("sentence").asString()) : null;
        return new LetterAnswer(field, change, reason, words, onlyByClick);
    }

    /** The reply if it is one whole JSON object, else a node without anything in it. */
    private static JsonNode object(ModelResponse reply) {
        try {
            JsonNode json = JSON.readTree(reply.content());
            return reply.finishReason() == FinishReason.STOP && json.isObject() ? json : MissingNode.getInstance();
        } catch (JacksonException e) { // its message quotes the reply: nobody gets to see it
            return MissingNode.getInstance();
        }
    }

    private static Optional<Change> value(Field field, JsonNode answer) {
        if (field.of() == Field.Of.WHEELS) {
            return answer.isInt() ? Optional.of(new Change.NewWheels(field.order(), answer.asInt()))
                    : Optional.empty();
        }
        return Calendar.read(answer.asString("")).map(day -> new Change.NewDay(field.order(), day));
    }
}
