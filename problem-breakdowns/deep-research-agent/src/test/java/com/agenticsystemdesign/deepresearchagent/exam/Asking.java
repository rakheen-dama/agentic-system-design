package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Added;
import com.agenticsystemdesign.deepresearchagent.exam.Result.By;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Place;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Search;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Stop;
import com.agenticsystemdesign.deepresearchagent.exam.Result.Who;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.UnreadableReplyException;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Proposer;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.research.Outcome;
import com.agenticsystemdesign.deepresearchagent.research.Research;
import com.agenticsystemdesign.deepresearchagent.research.Result.Ended;
import com.agenticsystemdesign.deepresearchagent.research.Row;
import com.agenticsystemdesign.deepresearchagent.rivals.Answer;
import com.agenticsystemdesign.deepresearchagent.rivals.OneAgent;
import com.agenticsystemdesign.deepresearchagent.rivals.OnePrompt;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.sources.Judged;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Asks one version, by the same classes as the app, and writes down what came of it. Without a database: the ledger is one in
 * memory.
 *
 * @param reader the gateway with the window for one page
 * @param wide   the one for many
 */
record Asking(ModelGateway reader, ModelGateway wide, Run run) {

    /** What one version said, before anybody knows what it cost. The fields are those of {@link Result}. */
    record Said(Stop stop, String says, int sources, Added codeSays, List<Place> places, List<Search> searches,
                List<String> opened, String text) { }

    Said question(ExamQuestion question, Who who) {
        return switch (who) {
            case PLAIN_AGENT, CAREFUL_AGENT -> agent(new OneAgent(who == Who.CAREFUL_AGENT, question.web(), wide)
                    .answer(question.question(), question.asked(), run));
            case ONE_PROMPT -> onePrompt(question);
            case MODULE -> module(question);
            default -> throw new IllegalArgumentException(who + " takes no single question");
        };
    }

    Said decision(Decision decision, Who who) {
        return switch (who) {
            case AGENT_ALONE -> agent(new OneAgent(false, decision.web(), wide).answer(decision.asked(), run).orElseThrow());
            case PROPOSER -> proposer(decision);
            default -> throw new IllegalArgumentException(who + " takes no decision");
        };
    }

    // ── The versions to compare with ─────────────────────────────────

    private Said agent(Answer answer) {
        return new Said(null, answer.says(), answer.sources(), null, List.of(), run.trace().stream()
                .filter(event -> event.kind().equals("SEARCH"))
                .map(event -> new Search((String) event.data().get("words"), texts(event.data().get("brought")))).toList(),
                run.trace().stream().filter(event -> event.kind().equals("OPEN")).map(event -> (String) event.data().get("page"))
                        .distinct().toList(), answer.why());
    }

    private static List<String> texts(Object list) {
        return ((List<?>) list).stream().map(String.class::cast).toList();
    }

    private Said onePrompt(ExamQuestion question) {
        OnePrompt.Twice twice = new OnePrompt(question.web(), wide).ask(question.question(), question.asked(), run);
        return new Said(null, twice.model().says(), twice.model().sources(),
                new Added(twice.code().says(), twice.code().sources()), twice.rows().stream().map(Asking::place).toList(),
                List.of(), List.of(), twice.model().why());
    }

    private static Place place(Judged row) {
        return new Place(row.reading().page().url(), Outcome.ANSWERS.name(), row.reading().answer(), row.standing().name(), null,
                null, row.because().map(because -> because.page().url()).orElse(null), List.of());
    }

    // ── This module, as it makes a report on one question ────────────

    private Said module(ExamQuestion question) {
        var result = new Research(question.web().on(question.asked().on()), new Library(new NotebookLedger()),
                new Reader(reader, run, question.asked().sold()), question.asked().since()).ask(question.question());
        Stop stop = switch (result.ended()) {
            case SEARCHED -> null;
            case RUN_LIMIT -> new Stop(By.OUR_LIMIT, "the run's calls or its money are used up");
            case NO_MODEL -> new Stop(By.MODEL, "the model gave no answer"); // the calls say why
        };
        return new Said(stop, isUnusable(result) ? "NO_USABLE_REPLY" : result.answer(), result.counted().size(), null,
                result.rows().stream().map(Asking::place).toList(), searches(result), List.of(), null);
    }

    /** No page answers, and of at least one nobody knows, because its reply couldn't be read: that is no "not known". */
    private static boolean isUnusable(com.agenticsystemdesign.deepresearchagent.research.Result result) {
        return result.rows().stream().noneMatch(row -> row.outcome() == Outcome.ANSWERS)
                && result.rows().stream().anyMatch(row -> row.outcome() == Outcome.UNREADABLE);
    }

    private static List<Search> searches(com.agenticsystemdesign.deepresearchagent.research.Result result) {
        return Stream.iterate(1, nr -> nr <= result.searches().size(), nr -> nr + 1).map(nr ->
                new Search(result.searches().get(nr - 1), result.rows().stream().filter(row -> row.search() == nr)
                        .map(row -> row.page().page().url()).toList())).toList();
    }

    private static Place place(Row row) {
        String url = row.page().page().url();
        if (row.note().isEmpty()) {
            return new Place(url, row.outcome().name(), null, null, null, null, null, List.of());
        }
        return new Place(url, row.outcome().name(), row.note().get().answer(), row.standing().orElseThrow().name(),
                row.reading().says(), row.reading().how(), row.because().map(SavedPage::page).map(page -> page.url()).orElse(null),
                row.askedAgain().stream().map(asked -> asked.newer().page().url() + " " + asked.word()).toList());
    }

    // ── Who thinks of the questions ──────────────────────────────────

    private Said proposer(Decision decision) {
        try {
            String proposals = new Proposer(reader).propose(decision.asked().asks(), run).stream()
                    .map(Proposer.Proposal::text).collect(Collectors.joining("\n"));
            return new Said(null, "PROPOSALS", 0, null, List.of(), List.of(), List.of(), proposals);
        } catch (UnreadableReplyException e) {
            return new Said(null, "NO_USABLE_REPLY", 0, null, List.of(), List.of(), List.of(), "");
        }
    }
}
