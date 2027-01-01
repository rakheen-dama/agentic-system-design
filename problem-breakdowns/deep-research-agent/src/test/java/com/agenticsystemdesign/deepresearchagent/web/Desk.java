package com.agenticsystemdesign.deepresearchagent.web;

import com.agenticsystemdesign.deepresearchagent.NotebookLedger;
import com.agenticsystemdesign.deepresearchagent.Recorded;
import com.agenticsystemdesign.deepresearchagent.ReplayedModel;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelRequest;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ScriptedModel;
import com.agenticsystemdesign.deepresearchagent.question.Proposer.Proposal;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.research.Result;
import com.agenticsystemdesign.deepresearchagent.rivals.Rival;
import com.agenticsystemdesign.deepresearchagent.rivals.Version;
import com.agenticsystemdesign.deepresearchagent.run.Runs;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.web.ReportController.Line;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/** The app without Spring and without Postgres: its endpoints, a web, a scripted model, and a ledger in memory. */
public final class Desk {

    public static final LocalDate OCTOBER = LocalDate.of(2026, 10, 12);
    public static final LocalDate MARCH = LocalDate.of(2027, 3, 1);
    public static final String TOWN = "Should Hollinmere replace its old street lights with LED lights?";

    public final ScriptedModel model = new ScriptedModel();
    public final NotebookLedger ledger;
    private final QuestionController questions;
    private final ReportController reports;

    public Desk(FrozenWeb web, Function<ModelRequest, ModelResponse> replies) {
        this(web, replies, new NotebookLedger(), 400);
    }

    public Desk(FrozenWeb web, Function<ModelRequest, ModelResponse> replies, NotebookLedger ledger, int maxSteps) {
        model.respondWith(replies);
        this.ledger = ledger;
        Runs runs = new Runs(1.00, maxSteps);
        ModelGateway gateway = ReplayedModel.gateway(model);
        this.questions = new QuestionController(gateway, runs);
        this.reports = new ReportController(new Reports(runs, gateway, web, ledger,
                new DefaultListableBeanFactory().getBeanProvider(Rival.class)), web);
    }

    public List<Proposal> propose(String asks) {
        return questions.propose(new QuestionController.Request(asks)).questions();
    }

    /** Sends the list, waits for the end, and reads the report. */
    public String ask(LocalDate day, Question... list) {
        String id = reports.start(new ReportController.Request(TOWN, day, Recorded.SINCE, "street lights", Version.SOURCES,
                Stream.of(list).map(one -> new Line(null, one.text(), one.kind(), one.words())).toList())).report();
        for (int i = 0; i < 2_000; i++) {
            String report = read(id);
            if (!report.endsWith("\nstill working\n")) {
                return report;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("the report doesn't end");
    }

    public String read(String report) {
        return reports.report(report);
    }

    /** What came of the only question of the newest report. */
    public Result result() {
        int newest = 1;
        while (ledger.report(newest + 1).isPresent()) {
            newest++;
        }
        return ledger.report(newest).orElseThrow().results().get(1);
    }
}
