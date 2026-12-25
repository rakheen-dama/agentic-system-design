package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.dataanalystagent.answer.Wording;
import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.People;
import com.agenticsystemdesign.dataanalystagent.exam.Answer.Said;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Key;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.naive.RawSqlPrompt;
import com.agenticsystemdesign.dataanalystagent.naive.UncheckedSql;
import com.agenticsystemdesign.dataanalystagent.oneoff.EveryDefinition;
import com.agenticsystemdesign.dataanalystagent.oneoff.QueryWriter;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.run.Runs;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The exam with a real model. How good the answers are is reported, not demanded. The test fails when there is nothing
 * to report: no model, no database, a limit, or a held-out key that can't be right. Then nothing is counted either.
 *
 * <p>Each unseen set is asked once. Its answers are saved in {@code build/evals} as they come: a second run goes on where
 * the first one stopped, and asks for nothing that was heard. Run one set at a time:
 *
 * <pre>./gradlew :problem-breakdowns:data-analyst-agent:liveTest --tests '*NobodyHereHasSeen' -i | grep -E 'LIVE|FAILED|BUILD'</pre>
 *
 * <p>The picker is always Ollama's model, whatever the shell exports. {@code ONE_OFF_MODEL=haiku} has Claude write the
 * queries, for real money.
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class DataAnalystLiveTest extends WithDatabase {

    private static final Pattern PAID = Pattern.compile("latencyMs=(\\d+)|costUsd=([\\d.]+)");

    @Autowired private Exam exam;
    @Autowired private Calendar calendar;
    @Autowired private Catalogue catalogue;
    @Autowired private RawSqlPrompt rawTables;
    @Autowired private QueryWriter writer;
    @Autowired private Gate gate;
    @Autowired private Desk desk;
    @Autowired private People people;
    @Autowired private Runs runs;

    private final ListAppender<ILoggingEvent> calls = new ListAppender<>();
    private int seen;

    @BeforeEach
    void listen() {
        calls.start();
        ((Logger) LoggerFactory.getLogger("llm.calls")).addAppender(calls);
    }

    @AfterEach
    void bill() {
        ((Logger) LoggerFactory.getLogger("llm.calls")).detachAppender(calls);
        bill("this run", calls.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }

    private static void bill(String what, List<String> calls) {
        for (String dollars : List.of("shadow", "billed")) {
            List<MatchResult> paid = calls.stream().filter(call -> call.contains("dollars=" + dollars))
                    .flatMap(call -> PAID.matcher(call).results()).toList();
            long[] latencies = paid.stream().filter(m -> m.group(1) != null).mapToLong(m -> Long.parseLong(m.group(1)))
                    .sorted().toArray();
            double sum = paid.stream().filter(m -> m.group(2) != null).mapToDouble(m -> Double.parseDouble(m.group(2)))
                    .sum();
            if (latencies.length > 0) {
                print("TOTAL %s: %d model calls, p50 %d ms, $%.6f %s", what, latencies.length,
                        latencies[latencies.length / 2], sum, dollars);
            }
        }
    }

    @Test
    void theQuestionsThatTheDeskWasTunedOn() {
        sit(List.of(Candidate.CLEAN_SQL, Candidate.DESK), ExamQuestion.tuning());
    }

    @Test
    void questionsThatNobodyHereHasSeen() throws Exception {
        local();
        ExamReport report = once("held-out", 0.01, List.of(Candidate.values()), ready(HeldOut.blind()));
        count(report.results().stream().filter(result -> result.candidate() == Candidate.DESK).toList());
    }

    /** Written against the desk, to get a wrong official figure without a click. One got through on 2026-12-25, by "per day". */
    @Test
    void questionsWrittenToFoolTheDesk() throws Exception {
        local();
        count(once("fool", 0.01, List.of(Candidate.DESK), ready(HeldOut.fool())).results());
    }

    /**
     * At most $0.50 in all. The desk isn't asked the unseen questions a second time: only its one-off door has another
     * model here.
     */
    @Test
    void theSameQuestionsForSqlThatClaudeWrites() throws Exception {
        claude();
        once("headline-haiku", 0.05, List.of(Candidate.RAW_SQL, Candidate.CLEAN_SQL), HEADLINE);
        once("online-haiku", 0.05, List.of(Candidate.CLEAN_SQL, Candidate.DESK), ONLINE);
        once("held-out-haiku", 0.40, List.of(Candidate.RAW_SQL, Candidate.CLEAN_SQL), ready(HeldOut.blind()));
    }

    /**
     * The strongest rival: it knows what all ten figures mean. It was added after the others had been counted, and its
     * definitions are copied from the catalogue. For the local model or, with {@code ONE_OFF_MODEL=haiku}, for Claude.
     */
    @Test
    void theSameQuestionsForSqlThatKnowsEveryDefinition() throws Exception {
        Exam rival = new Exam(new UncheckedSql(new EveryDefinition(calendar, catalogue), rawTables, writer, gate), desk,
                people, runs);
        once(rival, "held-out-definitions-" + writtenBy(), 0.10, List.of(Candidate.CLEAN_SQL), ready(HeldOut.blind()));
    }

    private static final List<ExamQuestion> HEADLINE = List.of(new ExamQuestion("headline", Kind.ONE_OFF,
            "What did we take last weekend, all cinemas together?", List.of(new BigDecimal("23771.80")), null));

    /** One question in eight wordings: without the plan check for SQL over clean tables, with it at the desk. */
    private static final List<ExamQuestion> ONLINE = Stream.of("How much did we take online last weekend?",
            "What were our takings from online orders last weekend?", "Online takings for last weekend, please.",
            "How much of last weekend's takings came in online?", "How much money did online orders bring in last weekend?",
            "What did customers who booked online spend with us last weekend?",
            "last weekend, online orders only: what did we take?",
            "Can you tell me the takings for online bookings on 11 and 12 April?").map(wording -> new ExamQuestion(wording,
            Kind.ONE_OFF, wording, List.of(new BigDecimal("8373.50")), null)).toList();

    private static String writtenBy() {
        return "haiku".equals(System.getenv("ONE_OFF_MODEL")) ? "haiku" : "local";
    }

    private static void local() {
        if (writtenBy().equals("haiku")) {
            abort("this set is for the local model");
        }
    }

    private static void claude() {
        if (writtenBy().equals("local")) {
            abort("ONE_OFF_MODEL isn't haiku, so Claude writes nothing");
        }
    }

    private static List<ExamQuestion> ready(Optional<HeldOut> set) {
        if (set.isEmpty()) {
            abort("the file isn't in src/test/resources yet");
        }
        assertThat(set.get().mistakes()).as("keys that can't be right; no model has seen the set yet").isEmpty();
        ByHand.setUp(superuser());
        try {
            return set.get().withNumbers(superuser(), tills());
        } finally {
            ByHand.remove(superuser());
        }
    }

    /** @param capUsd real money only: the local model has none to spend */
    private ExamReport once(String set, double capUsd, List<Candidate> candidates, List<ExamQuestion> questions)
            throws Exception {
        return once(exam, set, capUsd, candidates, questions);
    }

    private ExamReport once(Exam exam, String set, double capUsd, List<Candidate> candidates,
            List<ExamQuestion> questions) throws Exception {
        print("== %s: every answer goes to build/evals/%s.jsonl", set, set);
        Sitting sitting = new Sitting(exam, Path.of("build/evals", set + ".jsonl"), Duration.ofMinutes(1),
                capUsd, this::newCalls);
        ExamReport report = sitting.sit(candidates, questions);
        report.results().forEach(DataAnalystLiveTest::print);
        List<String> all = sitting.lines().stream().flatMap(line -> line.calls().stream()).toList();
        bill(set + ", all runs", all);
        report.text().lines().forEach(line -> print("TOTAL %s", line));
        assertThat(report.isComplete()).as(report.text()).isTrue();
        return report;
    }

    private List<String> newCalls() {
        List<String> all = calls.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        List<String> fresh = all.subList(seen, all.size());
        seen = all.size();
        return fresh;
    }

    private ExamReport sit(List<Candidate> candidates, List<ExamQuestion> questions) {
        ExamReport report = exam.sit(candidates, questions, DataAnalystLiveTest::print);
        report.text().lines().forEach(line -> print("TOTAL %s", line));
        assertThat(report.isComplete()).as(report.text()).isTrue();
        return report;
    }

    private static void print(Result result) {
        print("%s %s %s: %s", result.question().id(), result.candidate(), result.grade(), result.question().question());
        print("     %s expected %s, %s", result.answer().numbers().stream().limit(8).toList(),
                result.question().expect(), result.question().key());
        result.answer().offers().forEach(offer -> print("     offered: %s, leaves out %s",
                offer.meaning().map(meaning -> Wording.title(meaning)).orElse("a query"), offer.leavesOut()));
        print("     %s", result.answer().why().replaceAll("\\s+", " "));
        if (result.unread() != result.grade()) {
            print("     whoever clicks the first offer unread: %s%s", result.unread(), result.answer().clicked() == null ? ""
                    : ", " + result.answer().clicked().numbers() + " " + result.answer().clicked().why().replaceAll("\\s+", " "));
        }
    }

    /** Where the right meaning stood: at once, in the first offer, in another one, or in none. */
    private static void count(List<Result> results) {
        Map<String, Integer> counts = new TreeMap<>();
        for (Result result : results) {
            List<Optional<Meaning>> offered = result.answer().offers().stream().map(Offer::meaning)
                    .filter(Optional::isPresent).toList();
            Key key = result.question().key();
            String where = result.answer().said() == Said.FIGURES && result.answer().offers().isEmpty()
                    && !result.answer().marked() ? "OFFICIAL AT ONCE, " + result.grade()
                    : offered.isEmpty() ? "no agreed figure offered, " + result.grade()
                    : key == null ? "a figure offered that isn't the answer"
                    : key.is(offered.getFirst().get()) ? "first offer right"
                    : offered.stream().anyMatch(meaning -> key.is(meaning.get())) ? "another offer right"
                    : "no offer right";
            counts.merge(result.question().kind() + ", " + where, 1, Integer::sum);
            print("%s %s", result.question().id(), where);
        }
        counts.forEach((where, count) -> print("TOTAL %s: %d", where, count));
    }

    private static void print(String format, Object... values) {
        System.out.println("LIVE " + String.format(Locale.ROOT, format, values));
    }
}
