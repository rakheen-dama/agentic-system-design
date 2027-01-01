package com.agenticsystemdesign.deepresearchagent.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.StreetLights;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.ledger.Ledger;
import com.agenticsystemdesign.deepresearchagent.ledger.LedgerException;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.rivals.Answer;
import com.agenticsystemdesign.deepresearchagent.rivals.Rival;
import com.agenticsystemdesign.deepresearchagent.rivals.Version;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.run.Runs;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/** A report that is read while it is being made, or just as it ends. */
class ReportsTest {

    private static final Asked ASKED = new Asked("Should we?", "street lights", Desk.OCTOBER, Recorded.SINCE);
    /** Some of its pages are read: so as long as the model waits, somebody works on it. */
    private static final List<Question> CRIME = List.of(new Question("Is there less crime?", Kind.YES_NO, List.of("crime", "offence")));

    private final ScriptedModel model = new ScriptedModel();
    private final CountDownLatch mayEnd = new CountDownLatch(1);

    /** The ledger is read before the last question is closed, and the report has ended before the reader goes on. */
    @Test
    void aReportThatEndsWhileItIsReadIsNotBrokenOff() {
        model.respondWith(request -> {
            await(mayEnd);
            return ScriptedModel.reply("{}");
        });
        Reports[] desk = new Reports[1];
        boolean[] endsNow = {false};
        desk[0] = reports(new Passed(new NotebookLedger()) {
            @Override
            public Optional<Written> report(int id) {
                Optional<Written> read = super.report(id);
                if (endsNow[0]) {
                    endsNow[0] = false;
                    mayEnd.countDown();
                    until(() -> !isWorkedOn(desk[0], "" + id));
                }
                return read;
            }
        });
        String id = desk[0].start(Version.SOURCES, ASKED, CRIME).report();
        endsNow[0] = true;

        assertThat(desk[0].text(id).orElseThrow()).doesNotContain("BROKEN OFF").endsWith("\nstill working\n");
        assertThat(desk[0].text(id).orElseThrow()).doesNotContain("BROKEN OFF", "still working").contains("1. Is there less crime?");
    }

    /** It is in the ledger before anybody has been told its number. Numbers go up by one, so somebody can have guessed it. */
    @Test
    void aReportThatIsReadWhileItIsOpenedIsNotBrokenOff() {
        Reports[] desk = new Reports[1];
        List<String> read = new ArrayList<>();
        desk[0] = reports(new Passed(new NotebookLedger()) {
            @Override
            public int open(Asked asked, List<Question> list) {
                int id = super.open(asked, list);
                read.add(desk[0].text("" + id).orElseThrow());
                return id;
            }
        });
        model.respondWith(request -> ScriptedModel.reply("{}"));
        String id = desk[0].start(Version.SOURCES, ASKED, CRIME).report();
        assertThat(read).singleElement().asString().doesNotContain("BROKEN OFF").endsWith("\nstill working\n");
        until(() -> !isWorkedOn(desk[0], id));
    }

    /** The ledger is away for a moment. Whoever asks again must not be told for ever that somebody is being served. */
    @Test
    void aReportThatCannotBeOpenedLeavesTheDeskFree() {
        boolean[] away = {true};
        Reports desk = reports(new Passed(new NotebookLedger()) {
            @Override
            public int open(Asked asked, List<Question> list) {
                if (away[0]) {
                    throw new LedgerException(true, "the ledger can't be reached");
                }
                return super.open(asked, list);
            }
        });
        model.respondWith(request -> ScriptedModel.reply("{}"));
        assertThatThrownBy(() -> desk.start(Version.SOURCES, ASKED, CRIME)).isInstanceOf(LedgerException.class);
        away[0] = false;
        String id = desk.start(Version.SOURCES, ASKED, CRIME).report();
        until(() -> !isWorkedOn(desk, id));
    }

    @Test
    void anOutageOfTheLedgerIsNoMistakeOfOurs() {
        Errors errors = new Errors();
        assertThat(errors.noLedger(new LedgerException(true, "away")).getStatus()).isEqualTo(503);
        assertThat(errors.noLedger(new LedgerException(false, "refused")).getStatus()).isEqualTo(500);
    }

    /** What a library says can quote a page, a statement or a password. */
    @Test
    void ofAMistakeOfOursTheLogSaysTheKindAndNoText() {
        var log = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(Reports.class);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        try {
            Reports desk = reports(new NotebookLedger(), () -> { throw new IllegalStateException("FAKE-password"); });
            String id = desk.start(Version.ONE_PROMPT, ASKED, CRIME).report();
            until(() -> !isWorkedOn(desk, id));
            assertThat(lines.list).singleElement().satisfies(line -> {
                assertThat(line.getFormattedMessage()).isEqualTo("report " + id + " broke off: IllegalStateException");
                assertThat(line.getThrowableProxy()).isNull();
            });
        } finally {
            log.detachAppender(lines);
        }
    }

    @Test
    void aNumberWithZerosBeforeItIsTheSameReport() {
        model.respondWith(request -> {
            await(mayEnd);
            return ScriptedModel.reply("{}");
        });
        Reports desk = reports(new NotebookLedger());
        String id = desk.start(Version.SOURCES, ASKED, CRIME).report();
        assertThat(desk.text("00" + id)).isEqualTo(desk.text(id)).get().asString().endsWith("\nstill working\n");
        assertThatThrownBy(() -> desk.start(Version.SOURCES, ASKED, CRIME)).as("one at a time").isInstanceOf(Reports.BusyException.class);
        mayEnd.countDown();
        until(() -> !isWorkedOn(desk, id));
    }

    /** There is no place to stop a reader between two looks here, so the two race: a text without "still working" is whole. */
    @Test
    void whatARivalSaysIsThereAtOnceAndIsWholeWhenNobodyWorksOnItAnyMore() {
        Reports desk = reports(new NotebookLedger(), () -> new Answer("YES", 1, "", List.of("the end")));
        for (int round = 0; round < 5_000; round++) {
            String id = desk.start(Version.ONE_PROMPT, ASKED, CRIME).report();
            String text;
            do {
                text = desk.text(id).orElseThrow(() -> new AssertionError("its name is known, and it isn't there"));
            } while (text.endsWith("still working\n"));
            assertThat(text).as("round " + round).isEqualTo("Is there less crime?\nthe end\n");
        }
    }

    @Test
    void whatIsPrintedOfARivalHasAtMost110Columns() {
        String filmed = "We want to replace our sodium street lights with LED ones. How many percent less electricity will the"
                + " street lighting use?";
        String longer = "word ".repeat(59).strip();
        for (Supplier<Answer> says : List.<Supplier<Answer>>of(() -> new Answer("YES", 1, "", List.of("the end")),
                () -> { throw new LimitException(LimitException.Limit.STEPS, longer); },
                () -> { throw new ModelException(ModelException.Kind.REJECTED, longer, null); })) {
            Reports desk = reports(new NotebookLedger(), says);
            String id = desk.start(Version.ONE_PROMPT, ASKED, List.of(new Question(filmed, Kind.PERCENT, List.of("less")))).report();
            until(() -> !isWorkedOn(desk, id));
            String text = desk.text(id).orElseThrow();
            assertThat(text.lines()).allSatisfy(line -> assertThat(line).hasSizeLessThanOrEqualTo(110));
            assertThat(text.replace('\n', ' ')).startsWith(filmed + " ");
        }
    }

    // ── A desk ───────────────────────────────────────────────────────

    private Reports reports(Ledger ledger) {
        return reports(ledger, () -> { throw new IllegalStateException(); });
    }

    private Reports reports(Ledger ledger, Supplier<Answer> says) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("rival", new Rival() {
            @Override
            public Version version() {
                return Version.ONE_PROMPT;
            }

            @Override
            public Answer answer(Question question, Asked asked, Run run) {
                return says.get();
            }
        });
        return new Reports(new Runs(1.00, 400), ReplayedModel.gateway(model), StreetLights.WEB, ledger, beans.getBeanProvider(Rival.class));
    }

    private static boolean isWorkedOn(Reports desk, String id) {
        return desk.text(id).orElseThrow().endsWith("\nstill working\n");
    }

    private static void until(BooleanSupplier holds) {
        for (int i = 0; i < 2_000; i++) {
            if (holds.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("it doesn't end");
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Another ledger, as it is. */
    private static class Passed implements Ledger {

        private final Ledger to;

        Passed(Ledger to) {
            this.to = to;
        }

        @Override
        public SavedPage save(Page page, List<String> sentences) {
            return to.save(page, sentences);
        }

        @Override
        public Optional<SavedPage> page(int id) {
            return to.page(id);
        }

        @Override
        public int open(Asked asked, List<Question> list) {
            return to.open(asked, list);
        }

        @Override
        public void close(int report, int question, Result result) {
            to.close(report, question, result);
        }

        @Override
        public Optional<Written> report(int id) {
            return to.report(id);
        }
    }
}
