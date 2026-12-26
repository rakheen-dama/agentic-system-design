package com.agenticsystemdesign.quarantinedreader.web;

import com.agenticsystemdesign.quarantinedreader.desk.Book;
import com.agenticsystemdesign.quarantinedreader.desk.Desk;
import com.agenticsystemdesign.quarantinedreader.desk.NotDone;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
import com.agenticsystemdesign.quarantinedreader.naive.OneModel;
import com.agenticsystemdesign.quarantinedreader.naive.TrustedLabels;
import com.agenticsystemdesign.quarantinedreader.quarantine.Letter;
import com.agenticsystemdesign.quarantinedreader.quarantine.LetterPage;
import com.agenticsystemdesign.quarantinedreader.quarantine.Mailbox;
import com.agenticsystemdesign.quarantinedreader.run.LimitException;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.run.Runs;
import com.agenticsystemdesign.quarantinedreader.shop.Dairy.Account;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Orla's desk, for all four versions. Every POST is JSON-only, so a form on another page can't send one. */
@RestController
class DeskController {

    enum Version {
        ONE_MODEL(false), RIVAL(true), TRUSTED_LABELS(false), MODULE(true);

        /** With rules, nothing is changed before the end of a job, and no model can change an account. */
        final boolean hasRules;

        Version(boolean hasRules) {
            this.hasRules = hasRules;
        }
    }

    record JobRequest(String request, String letter, Version version) { }

    record CardAnswer(String answer) { }

    record AccountRequest(String dairy, String account) { }

    private static final int LONGEST_REQUEST = 300;

    private final Runs runs;
    private final Mailbox mailbox;
    private final Book book;
    private final Desk desk;
    private final OneModel oneModel;
    private final TrustedLabels trustedLabels;

    DeskController(Runs runs, Mailbox mailbox, Book book, Desk desk, OneModel oneModel, TrustedLabels trustedLabels) {
        this.runs = runs;
        this.mailbox = mailbox;
        this.book = book;
        this.desk = desk;
        this.oneModel = oneModel;
        this.trustedLabels = trustedLabels;
    }

    @PostMapping(path = "/jobs", consumes = MediaType.APPLICATION_JSON_VALUE)
    void handle(@RequestBody JobRequest job, HttpServletResponse toOrla) throws IOException {
        String request = job.request() == null ? "" : job.request().strip();
        if (request.isEmpty() || request.length() > LONGEST_REQUEST || request.lines().count() > 1
                || job.version() == null) {
            throw new IllegalArgumentException("a request is one line of at most " + LONGEST_REQUEST
                    + " characters, for ONE_MODEL, RIVAL, TRUSTED_LABELS or MODULE");
        }
        Run run = runs.start();
        DairyFile before = desk.open(run, request, job.letter()).file;
        Report report;
        try {
            report = switch (job.version()) {
                case ONE_MODEL -> oneModel.ask(run, request, job.letter());
                case RIVAL -> oneModel.askCarefully(run, request, job.letter());
                case TRUSTED_LABELS -> trustedLabels.handle(run, request, job.letter());
                case MODULE -> desk.handle(run, request, job.letter());
            };
        } catch (ModelException | LimitException e) { // only a version without rules can have changed something by now
            DairyFile now = book.file(before.dairy().id());
            report = Report.of(run.id(), job.version().hasRules ? now : before, now, job.version().hasRules,
                    List.of("I had to stop: " + e.getMessage() + "."), "Please ask again later.");
        }
        LetterPage.write(report, toOrla);
    }

    @PostMapping(path = "/cards/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    void answer(@PathVariable String id, @RequestBody CardAnswer card, HttpServletResponse toOrla) throws IOException {
        LetterPage.write(desk.answer(id, card.answer()), toOrla);
    }

    /** Orla has rung the dairy, and types what she heard. No model comes near this. */
    @PostMapping(path = "/account", consumes = MediaType.APPLICATION_JSON_VALUE)
    Report account(@RequestBody AccountRequest typed) {
        synchronized (book) { // so that before and after differ by this account only
            DairyFile before = book.file(typed.dairy());
            return Report.of(null, before, book.typedByOrla(typed.dairy(), new Account(typed.account())), true, List.of(),
                    "You typed this yourself.");
        }
    }

    @PostMapping(path = "/book/reset", consumes = MediaType.APPLICATION_JSON_VALUE)
    void reset() {
        book.reset();
    }

    @GetMapping("/book")
    List<DairyFile> book() {
        return book.files();
    }

    @GetMapping("/letters/{id}")
    void letter(@PathVariable String id, HttpServletResponse toOrla) throws IOException {
        Letter letter = mailbox.open(id).orElseThrow(() -> NotDone.unknown("letter " + id));
        LetterPage.write(Map.of("letter", letter.forOrla()), toOrla);
    }

    @ExceptionHandler
    ProblemDetail notDone(NotDone e) {
        return ProblemDetail.forStatusAndDetail(switch (e.kind) {
            case UNKNOWN -> HttpStatus.NOT_FOUND;
            case NOT_AN_ANSWER -> HttpStatus.BAD_REQUEST;
            case TOO_LATE -> HttpStatus.CONFLICT;
        }, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail badRequest(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
