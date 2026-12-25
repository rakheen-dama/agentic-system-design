package com.agenticsystemdesign.dataanalystagent.web;

import com.agenticsystemdesign.dataanalystagent.answer.Questions;
import com.agenticsystemdesign.dataanalystagent.answer.Results;
import com.agenticsystemdesign.dataanalystagent.answer.Results.Stored;
import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.desk.Person;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Questions and answers. Nobody signs in: the request says who asks. Every POST is JSON-only. */
@RestController
class QuestionController {

    private static final int LONGEST = 500;

    record QuestionRequest(String person, String question) { }

    /** The id of an offer. "Option 1" could be another one by the time of the click. */
    record ChoiceRequest(UUID offer) { }

    record ResultView(UUID id, String label, String sql, Table table) { }

    /** @param figure null for a query written for the question */
    record OfferView(UUID id, String figure) { }

    record ReplyView(UUID id, String runId, Reply.Status status, String text, List<OfferView> offers,
                     ResultView result) {

        static ReplyView of(Reply reply) {
            return new ReplyView(reply.question(), reply.runId(), reply.status(), reply.text(),
                    reply.offers().stream().map(offer -> new OfferView(offer.id(),
                            offer.meaning().map(meaning -> meaning.figure().name()).orElse(null))).toList(),
                    reply.result().map(result -> new ResultView(result.id(), result.label(), result.query().sql(),
                            result.table())).orElse(null));
        }
    }

    private final Desk desk;
    private final People people;
    private final Questions questions;
    private final Results results;
    private final Catalogue catalogue;

    QuestionController(Desk desk, People people, Questions questions, Results results, Catalogue catalogue) {
        this.desk = desk;
        this.people = people;
        this.questions = questions;
        this.results = results;
        this.catalogue = catalogue;
    }

    @PostMapping(path = "/questions", consumes = MediaType.APPLICATION_JSON_VALUE)
    ReplyView ask(@RequestBody QuestionRequest request) {
        String question = text("question", request.question());
        Person person = people.find(request.person()).orElseThrow(() -> notFound("nobody called " + request.person()));
        return ReplyView.of(desk.ask(person, question));
    }

    @PostMapping(path = "/questions/{id}/choice", consumes = MediaType.APPLICATION_JSON_VALUE)
    ReplyView choose(@PathVariable UUID id, @RequestBody ChoiceRequest choice) {
        questions.find(id).orElseThrow(() -> notFound("no question " + id));
        if (choice.offer() == null) {
            throw badRequest("offer must be the id of one that the desk has shown");
        }
        return ReplyView.of(desk.choose(id, choice.offer()));
    }

    @GetMapping("/results/{id}")
    Stored result(@PathVariable UUID id) {
        return results.find(id).orElseThrow(() -> notFound("no result " + id));
    }

    @GetMapping("/figures")
    List<Figure> figures() {
        return catalogue.figures();
    }

    /** One line, so that a question can't be mistaken for part of an answer in a log or on a screen. */
    static String text(String field, String value) {
        String line = value == null ? "" : value.replaceAll("[\\s\\p{Cc}\\p{Zl}\\p{Zp}]+", " ").strip();
        if (line.isEmpty() || line.length() > LONGEST) {
            throw badRequest(field + " must have 1 to " + LONGEST + " characters");
        }
        return line;
    }

    private static ResponseStatusException badRequest(String why) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, why);
    }

    private static ResponseStatusException notFound(String what) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, what);
    }
}
