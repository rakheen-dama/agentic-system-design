package com.agenticsystemdesign.deepresearchagent.web;

import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.rivals.Version;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** A person sends the list, and reads the report. */
@RestController
class ReportController {

    private static final String TEXT = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8";
    private static final int MOST_QUESTIONS = 12;

    /** @param questions the list; only ONE_AGENT may come without one */
    record Request(String asks, LocalDate on, LocalDate since, String sold, Version version, List<Line> questions) { }

    /** One line of the list. {@code heading}: so that a proposal can be sent as it came; it isn't looked at. */
    record Line(String heading, String text, Kind kind, List<String> words) { }

    private final Reports reports;
    private final FrozenWeb web;

    ReportController(Reports reports, FrozenWeb web) {
        this.reports = reports;
        this.web = web;
    }

    /** 202: it is being worked on, and can be read as far as it is. */
    @PostMapping(path = "/reports", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    Reports.Started start(@RequestBody Request request) {
        Asked asked = new Asked(request.asks(), request.sold(), request.on(), request.since());
        List<Line> lines = request.questions() == null ? List.of() : request.questions();
        check(request.version() != null, "version is needed");
        check(web.covers(asked.on()), "on: this web has no pages of that year");
        check(!lines.isEmpty() || request.version() == Version.ONE_AGENT, "a list of questions is needed");
        check(lines.stream().allMatch(Objects::nonNull), "a question has a text, a kind and words");
        check(lines.size() <= MOST_QUESTIONS, "at most " + MOST_QUESTIONS + " questions");
        List<Question> list = lines.stream().map(line -> new Question(line.text(), line.kind(), line.words())).toList();
        check(new HashSet<>(list.stream().map(Question::text).toList()).size() == list.size(), "a question stands twice");
        return reports.start(request.version(), asked, list);
    }

    @GetMapping(path = "/reports/{id}", produces = TEXT)
    String report(@PathVariable String id) {
        return reports.text(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "no such report"));
    }

    private static void check(boolean holds, String why) {
        if (!holds) {
            throw new IllegalArgumentException(why);
        }
    }
}
