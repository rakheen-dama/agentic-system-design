package com.agenticsystemdesign.deepresearchagent.web;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.ledger.Ledger;
import com.agenticsystemdesign.deepresearchagent.library.Library;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.report.Report;
import com.agenticsystemdesign.deepresearchagent.research.Research;
import com.agenticsystemdesign.deepresearchagent.rivals.Answer;
import com.agenticsystemdesign.deepresearchagent.rivals.Rival;
import com.agenticsystemdesign.deepresearchagent.rivals.Screen;
import com.agenticsystemdesign.deepresearchagent.rivals.Version;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.run.Runs;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * One report at a time, on a thread of its own. This module's reports stand in the ledger; what a rival says
 * is kept in memory, and a restart forgets it.
 */
@Service
class Reports {

    private static final Logger LOG = LoggerFactory.getLogger(Reports.class);

    private static final int KEPT = 50;

    /** Another report is being made. */
    static final class BusyException extends RuntimeException {
        BusyException() {
            super("one report at a time: another one is being made");
        }
    }

    record Started(String report, String run) { }

    private final Runs runs;
    private final ModelGateway gateway;
    private final FrozenWeb web;
    private final Ledger ledger;
    private final List<Rival> rivals;
    private final AtomicReference<String> working = new AtomicReference<>();
    private final Map<String, List<String>> said = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, List<String>> eldest) {
            return size() > KEPT;
        }
    });

    Reports(Runs runs, ModelGateway gateway, FrozenWeb web, Ledger ledger, ObjectProvider<Rival> rivals) {
        this.runs = runs;
        this.gateway = gateway;
        this.web = web;
        this.ledger = ledger;
        this.rivals = rivals.orderedStream().toList();
    }

    /** @throws BusyException while another report is being made; nothing is started then */
    Started start(Version version, Asked asked, List<Question> list) {
        Run run = runs.start();
        if (version == Version.SOURCES) {
            return begin(run, () -> "" + ledger.open(asked, list), id -> research(Integer.parseInt(id), asked, list, run));
        }
        Rival rival = rivals.stream().filter(one -> one.version() == version).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("this version isn't there"));
        List<String> lines = new CopyOnWriteArrayList<>();
        return begin(run, () -> { // it can be read as soon as somebody knows its name
            said.put(run.id(), lines);
            return run.id();
        }, id -> ask(rival, asked, list, run, lines));
    }

    /**
     * Whether somebody works on it is looked up first, and then what is there. The other way round a report
     * that ends in between is half a report that nobody works on.
     */
    Optional<String> text(String id) {
        String now = working.get();
        if (id.matches("[0-9]{1,9}")) {
            int nr = Integer.parseInt(id); // 007 is 7
            boolean opening = "".equals(now); // it may be this one, and nobody has told us its number yet
            return ledger.report(nr).map(report -> Report.of(report, opening || String.valueOf(nr).equals(now)));
        }
        return Optional.ofNullable(said.get(id)).map(lines -> String.join("\n", lines)
                + (id.equals(now) ? "\n" + Report.WORKING : "") + "\n");
    }

    private Started begin(Run run, Supplier<String> named, Consumer<String> work) {
        if (!working.compareAndSet(null, "")) {
            throw new BusyException();
        }
        try {
            String id = named.get();
            working.set(id);
            Thread.startVirtualThread(() -> {
                try {
                    work.accept(id);
                } catch (Throwable mistake) { // ours: its text may hold what a page or a library says
                    LOG.error("report {} broke off: {}", id, mistake.getClass().getSimpleName());
                } finally {
                    working.set(null);
                }
            });
            return new Started(id, run.id());
        } catch (Throwable notStarted) { // nobody would ever end it
            working.set(null);
            throw notStarted;
        }
    }

    // ── This module ──────────────────────────────────────────────────

    private void research(int report, Asked asked, List<Question> list, Run run) {
        Research research = new Research(web.on(asked.on()), new Library(ledger),
                new Reader(gateway, run, asked.sold()), asked.since());
        for (int nr = 1; nr <= list.size(); nr++) {
            ledger.close(report, nr, research.ask(list.get(nr - 1)));
        }
    }

    // ── The versions to compare with ─────────────────────────────────

    private static void ask(Rival rival, Asked asked, List<Question> list, Run run, List<String> lines) {
        if (list.isEmpty()) {
            lines.addAll(orWhyNot(() -> rival.answer(asked, run).orElseThrow()));
        }
        for (Question question : list) {
            lines.addAll(Screen.fold(question.text(), ""));
            lines.addAll(orWhyNot(() -> rival.answer(question, asked, run)));
        }
    }

    private static List<String> orWhyNot(Supplier<Answer> answer) {
        try {
            return answer.get().lines();
        } catch (LimitException limit) {
            return Screen.fold("Stopped by a limit of ours: " + limit.getMessage(), "");
        } catch (ModelException outage) {
            return Screen.fold("No answer: " + outage.getMessage(), "");
        }
    }
}
