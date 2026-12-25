package com.agenticsystemdesign.dataanalystagent.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.abort;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.dataanalystagent.answer.Wording;
import com.agenticsystemdesign.dataanalystagent.exam.Answer.Said;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion.Key;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import com.agenticsystemdesign.dataanalystagent.read.Offer;
import com.agenticsystemdesign.dataanalystagent.support.ByHand;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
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
        List<ExamQuestion> questions = unseen("/held-out.yaml");
        ExamReport report = sit(List.of(Candidate.values()), questions);
        count(report.results().stream().filter(result -> result.candidate() == Candidate.DESK).toList());
    }

    /** Written against the desk: its claim is that none of them gets a wrong official figure without a click. */
    @Test
    void questionsWrittenToFoolTheDesk() throws Exception {
        count(sit(List.of(Candidate.DESK), unseen("/fool.yaml")).results());
    }

    private static List<ExamQuestion> unseen(String file) throws Exception {
        Optional<HeldOut> read = HeldOut.read(file);
        if (read.isEmpty()) {
            abort("src/test/resources" + file + " isn't there yet");
        }
        HeldOut heldOut = read.get();
        assertThat(heldOut.mistakes()).as("keys that can't be right; no model has seen the set yet").isEmpty();
        ByHand.setUp(superuser());
        try {
            return heldOut.withNumbers(superuser(), tills());
        } finally {
            ByHand.remove(superuser());
        }
    }

    private ExamReport sit(List<Candidate> candidates, List<ExamQuestion> questions) {
        ExamReport report = exam.sit(candidates, questions, this::print);
        report.text().lines().forEach(line -> print("TOTAL %s", line));
        assertThat(report.isComplete()).as(report.text()).isTrue();
        return report;
    }

    private void print(Result result) {
        print("%s %s %s: %s", result.question().id(), result.candidate(), result.grade(), result.question().question());
        print("     %s expected %s, %s", result.answer().numbers().stream().limit(8).toList(),
                result.question().expect(), result.question().key());
        result.answer().offers().forEach(offer -> print("     offered: %s, leaves out %s",
                offer.meaning().map(meaning -> Wording.title(meaning)).orElse("a query"), offer.leavesOut()));
        print("     %s", result.answer().why().replaceAll("\\s+", " "));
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
