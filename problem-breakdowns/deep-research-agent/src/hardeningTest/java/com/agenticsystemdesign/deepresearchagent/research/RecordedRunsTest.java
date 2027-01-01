package com.agenticsystemdesign.deepresearchagent.research;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.reader.AskedAgain;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.report.Report;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Forty-one questions that were asked of two real models before this module was written. With the same replies, Java sends
 * the same requests, letter for letter, and comes to the same rows, standings, answers and reports as the probe's Python.
 */
class RecordedRunsTest {

    @Test
    void javaAndTheProbeComeToTheSameReadingsStandingsAndReports() {
        for (Recorded run : Recorded.ALL) {
            ScriptedModel model = ReplayedModel.of(run);
            NotebookLedger ledger = new NotebookLedger();
            Asked asked = new Asked("Should we?", "street lights", run.day(), Recorded.SINCE);
            int report = ledger.open(asked, List.of(run.question()));

            Result result = new Research(run.web().on(run.day()), new Library(ledger),
                    new Reader(ReplayedModel.gateway(model), new Run("replay", 1.00, 400), asked.sold()), Recorded.SINCE)
                    .ask(run.question());
            ledger.close(report, 1, result);

            assertThat(result.rows().stream().map(RecordedRunsTest::inWords)).as(run.toString())
                    .containsExactlyElementsOf(run.saved().path("rows").valueStream().map(RecordedRunsTest::inWords).toList());
            assertThat(result.answer() + " " + result.counted().size()).as(run.toString())
                    .isEqualTo(run.saved().path("answer").asString() + " " + run.saved().path("sources").asInt());
            assertThat(model.received()).as(run.toString()).hasSize(run.saved().path("calls").asInt());
            assertThat(sinceItsDay(Report.of(ledger.report(report).orElseThrow(), false))).as(run.toString())
                    .isEqualTo(sinceItsDay(run.saved().path("report").asString()) + "\n");
        }
    }

    /** The probe's reports have no list, and no number before the question. */
    private static String sinceItsDay(String report) {
        return report.substring(report.indexOf("\nAsked on "));
    }

    private static String inWords(Row row) {
        String start = id(row.page()) + " " + row.search() + " " + row.outcome();
        return row.note().map(note -> String.join(" | ", start, note.answer(), row.page().sentence(note.says()),
                row.page().sentences(note.how()), row.page().sentence(note.paid()), note.found().name(),
                note.sells() ? "YES" : "NO", row.standing().orElseThrow().name(),
                row.because().map(RecordedRunsTest::id).orElse(""),
                row.askedAgain().stream().map(RecordedRunsTest::inWords).toList().toString())).orElse(start);
    }

    private static String inWords(AskedAgain asked) {
        return id(asked.newer()) + " " + asked.word() + " " + asked.newer().sentence(asked.sentence());
    }

    private static String id(SavedPage page) {
        return page.page().url().replaceAll(".*/", "");
    }

    private static String inWords(JsonNode row) {
        String start = row.path("page").asString() + " " + row.path("search").asInt() + " " + row.path("outcome").asString();
        if (!row.has("answer")) {
            return start;
        }
        return String.join(" | ", Stream.concat(Stream.of(start), Stream.of("answer", "says", "how", "paid", "found", "sells",
                "standing", "because").map(field -> row.path(field).asString())).toList()) + " | "
                + row.path("asked").valueStream().map(asked -> asked.get(0).asString() + " " + asked.get(1).asString() + " "
                + asked.get(2).asString()).toList();
    }
}
