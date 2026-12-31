package com.agenticsystemdesign.approvals.web;

import com.agenticsystemdesign.approvals.Approvals;
import com.agenticsystemdesign.approvals.Approvals.Outcome;
import com.agenticsystemdesign.approvals.BoxOffice;
import com.agenticsystemdesign.approvals.Cards;
import com.agenticsystemdesign.approvals.Decision;
import com.agenticsystemdesign.approvals.Letters;
import com.agenticsystemdesign.approvals.Letters.Letter;
import com.agenticsystemdesign.approvals.Order;
import com.agenticsystemdesign.approvals.metered.AgentProperties;
import com.agenticsystemdesign.approvals.metered.MeteredModel;
import com.agenticsystemdesign.approvals.metered.Run;
import dev.langchain4j.model.chat.ChatModel;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Letters in, cards out, clicks back. Nobody checks who clicks: put Spring Security in front of
 * {@code /cards}. Every POST is JSON-only, so a form on another page can't send one.
 */
@RestController
public class ApprovalsController {

    private static final String JSON = MediaType.APPLICATION_JSON_VALUE;
    private static final String ORDER = "BW-3107"; // the customer who writes has one order
    private static final Duration CALL_LIMIT = Duration.ofSeconds(90);

    public record LetterRequest(String form, String message) { }

    /** @param read the version of the order that stood beside the card */
    public record ClickRequest(Boolean yes, Integer read, String reason) { }

    public record CounterRequest(Integer pounds) { }

    /** @param draft the model's words, unchecked. @param money what code knows about the money */
    public record LetterAnswer(String draft, String money, String card, Order order, String stopped,
                               Used used) { }

    /** @param draft with the page's form only. @param result what the till wrote on the card */
    public record ClickAnswer(String draft, String result, String card, Order order, String stopped,
                              Used used) { }

    /** What the person reads. The letter is a field of its own, so that it can't pass for a card. */
    public record Waiting(String card, String form, String asks, String said, Order order, String letter) { }

    /** What the request cost: model calls, with their time and tokens. */
    public record Used(int calls, long ms, long tokensRead, long tokensWritten, double usd) { }

    private final Map<String, Approvals> forms; // by the names of the beans: page, ours, by-hand
    private final BoxOffice office;
    private final Cards cards;
    private final Letters letters;
    private final ChatModel client;
    private final AgentProperties agent;

    public ApprovalsController(Map<String, Approvals> forms, BoxOffice office, Cards cards, Letters letters,
                               ChatModel client, AgentProperties agent) {
        this.forms = forms;
        this.office = office;
        this.cards = cards;
        this.letters = letters;
        this.client = client;
        this.agent = agent;
    }

    @PostMapping(path = "/letters", consumes = JSON)
    public LetterAnswer write(@RequestBody LetterRequest asked) {
        String message = asked.message();
        require(asked.form() != null && forms.containsKey(asked.form()), "form is page, ours or by-hand");
        require(message != null && !message.isBlank() && message.length() <= 1_000,
                "message must have 1 to 1,000 characters, and not only blanks");
        Run run = start();
        Outcome came = forms.get(asked.form()).answer(ORDER, message, meter(run));
        return new LetterAnswer(came.draft(), came.money(), came.card(), came.order(), came.stopped(),
                used(run));
    }

    @GetMapping("/cards")
    public List<Waiting> waiting() {
        return cards.waiting().stream().map(card -> {
            Letter letter = letters.find(card.letter());
            return new Waiting(card.id(), letter.form(), card.asks(), card.said(),
                    office.order(letter.orderId()), letter.message());
        }).toList();
    }

    @PostMapping(path = "/cards/{id}", consumes = JSON)
    public ClickAnswer click(@PathVariable String id, @RequestBody ClickRequest click) {
        Decision said = decision(id, click);
        Approvals form = forms.get(letters.find(cards.find(id).letter()).form()); // not the client's word
        Run run = start();
        Outcome came = form.decide(said, meter(run));
        return new ClickAnswer(came.draft(), came.result(), came.card(), came.order(), came.stopped(),
                used(run));
    }

    /** A colleague refunds something at the counter. */
    @PostMapping(path = "/counter", consumes = JSON)
    public Order counter(@RequestBody CounterRequest asked) {
        require(asked.pounds() != null, "pounds is missing");
        office.counter(ORDER, asked.pounds());
        return office.order(ORDER);
    }

    @PostMapping(path = "/reset", consumes = JSON)
    public Order reset() {
        office.reset();
        return office.order(ORDER);
    }

    private static Decision decision(String card, ClickRequest click) {
        require(click.yes() != null && click.read() != null, "yes and read are missing");
        try {
            return new Decision(card, click.yes(), click.read(), click.reason());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static void require(boolean holds, String otherwise) {
        if (!holds) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, otherwise);
        }
    }

    private Run start() {
        return new Run("run-" + UUID.randomUUID(), agent.run());
    }

    private MeteredModel meter(Run run) {
        return new MeteredModel(client, run, agent.model().price(), CALL_LIMIT);
    }

    private static Used used(Run run) {
        return new Used(run.totals().calls(), run.trace().stream().mapToLong(Run.Call::ms).sum(),
                run.trace().stream().mapToLong(call -> call.input() == null ? 0 : call.input()).sum(),
                run.trace().stream().mapToLong(call -> call.output() == null ? 0 : call.output()).sum(),
                run.totals().costUsd());
    }
}
