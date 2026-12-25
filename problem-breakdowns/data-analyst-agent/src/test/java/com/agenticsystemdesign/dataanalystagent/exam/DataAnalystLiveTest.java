package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.answer.SavedResults;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Desk;
import com.agenticsystemdesign.dataanalystagent.desk.Reply;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Kind;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.exam.Grader.Grade;
import com.agenticsystemdesign.dataanalystagent.read.Option;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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
 * <p>The picker is always Ollama's model, whatever the shell exports. {@code ONE_OFF_MODEL=haiku} has Claude write the
 * queries, for real money.
 *
 * <pre>./gradlew :problem-breakdowns:data-analyst-agent:liveTest -i | grep -E 'LIVE|FAILED|BUILD'</pre>
 */
@Tag("live")
@SpringBootTest(properties = "agent.model.provider=ollama")
class DataAnalystLiveTest extends WithDatabase {

    private static final Pattern PAID = Pattern.compile("latencyMs=(\\d+)|costUsd=([\\d.]+)");

    @Autowired private Exam exam;
    @Autowired private Desk desk;
    @Autowired private SavedResults results;

    private final ListAppender<ILoggingEvent> calls = new ListAppender<>();

    @BeforeEach
    void listen() {
        calls.start();
        ((Logger) LoggerFactory.getLogger("llm.calls")).addAppender(calls);
    }

    @AfterEach
    void bill() {
        ((Logger) LoggerFactory.getLogger("llm.calls")).detachAppender(calls);
        List<MatchResult> paid = calls.list.stream().flatMap(call -> PAID.matcher(call.getFormattedMessage()).results())
                .toList();
        long[] latencies = paid.stream().filter(m -> m.group(1) != null).mapToLong(m -> Long.parseLong(m.group(1)))
                .sorted().toArray();
        double dollars = paid.stream().filter(m -> m.group(2) != null).mapToDouble(m -> Double.parseDouble(m.group(2)))
                .sum();
        print("TOTAL %d model calls, p50 %d ms, $%.6f", calls.list.size(),
                latencies.length == 0 ? 0 : latencies[latencies.length / 2], dollars);
    }

    @Test
    void theQuestionsThatTheDeskWasTunedOn() {
        sit(List.of(Candidate.CLEAN_SQL, Candidate.DESK), ExamQuestion.tuning());
    }

    @Test
    void questionsThatNobodyHereHasSeen() throws Exception {
        Optional<HeldOut> file = HeldOut.read();
        if (file.isEmpty()) {
            abort("src/test/resources/held-out.yaml isn't there yet");
        }
        HeldOut heldOut = file.get();
        assertThat(heldOut.mistakes()).as("keys that can't be right; no model has seen the set yet").isEmpty();
        List<ExamQuestion> questions;
        ByHand.setUp(superuser());
        try {
            questions = heldOut.withNumbers(superuser(), tills());
        } finally {
            ByHand.remove(superuser());
        }
        clickTheFirstOption(sit(List.of(Candidate.values()), questions), heldOut);
    }

    private ExamReport sit(List<Candidate> candidates, List<ExamQuestion> questions) {
        ExamReport report = exam.sit(candidates, questions, this::print);
        report.text().lines().forEach(line -> print("TOTAL %s", line));
        assertThat(report.isComplete()).as(report.text()).isTrue();
        report.results().forEach(result -> result.answer().reply().flatMap(Reply::result).ifPresent(this::check));
        return report;
    }

    private void print(Result result) {
        print("%s %s %s: %s", result.question().id(), result.candidate(), result.grade(), result.question().question());
        print("     %s%s%s", result.answer().numbers().stream().limit(8).toList(),
                result.answer().official() ? " OFFICIAL" : "", result.question().expect().isEmpty() ? ""
                        : " expected " + result.question().expect());
        if (result.answer().numbers().isEmpty() || result.candidate() != Candidate.DESK) {
            print("     %s", result.answer().why().replaceAll("\\s+", " "));
        }
    }

    /** An official result says what its reading says, in the database too. */
    private void check(SavedResult result) {
        SavedResults.Stored stored = results.find(result.id()).orElseThrow();
        assertThat(stored.official()).isEqualTo(result.isOfficial());
        if (result.query() instanceof OfficialQuery query) {
            Reading reading = query.reading();
            assertThat(stored.figure()).isEqualTo(reading.figure().name());
            assertThat(stored.sql()).contains("date '" + reading.period().from() + "' AND date '" + reading.period().to());
            reading.place().named().ifPresent(place -> assertThat(stored.sql()).contains("'" + place + "'"));
        }
    }

    /** How far one click goes for a clear question that the desk asked back about. Its label is "official" either way. */
    private void clickTheFirstOption(ExamReport report, HeldOut heldOut) {
        Map<String, HeldOut.Item> keys = heldOut.questions().stream()
                .collect(Collectors.toMap(HeldOut.Item::id, Function.identity()));
        Map<String, Integer> counts = new TreeMap<>();
        for (Result asked : report.results()) {
            if (asked.candidate() != Candidate.DESK || asked.question().kind() != Kind.FIGURE) {
                continue;
            }
            Reply reply = asked.answer().reply().orElseThrow();
            HeldOut.Item key = keys.get(asked.question().id());
            String said = reply.status() + (asked.grade() == Grade.RIGHT ? ", right" : "");
            if (!reply.options().isEmpty() && reply.options().getFirst() instanceof Option.Agreed first) {
                Reply clicked = desk.choose(reply.question(), first);
                boolean sameFigure = first.figure().equals(key.figure());
                boolean sameReading = clicked.result().map(SavedResult::query)
                        .filter(query -> key.isReadAs(((OfficialQuery) query).reading())).isPresent();
                said += ", first option: " + (sameReading ? "the right reading" : clicked.status()
                        + (sameFigure ? " with the right figure" : " with another figure"));
            }
            counts.merge(said, 1, Integer::sum);
            print("%s %s", key.id(), said);
        }
        counts.forEach((said, count) -> print("TOTAL of the clear questions, %s: %d", said, count));
    }

    private static void print(String format, Object... values) {
        System.out.println("LIVE " + String.format(Locale.ROOT, format, values));
    }
}
