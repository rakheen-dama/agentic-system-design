package com.agenticsystemdesign.deepresearchagent.web;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelException;
import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.rivals.Answer;
import com.agenticsystemdesign.deepresearchagent.rivals.Rival;
import com.agenticsystemdesign.deepresearchagent.rivals.Version;
import com.agenticsystemdesign.deepresearchagent.run.LimitException;
import com.agenticsystemdesign.deepresearchagent.run.Run;
import com.agenticsystemdesign.deepresearchagent.run.Runs;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * One report at a time, on a thread of its own. This module's reports stand in the ledger; what a rival says is kept in
 * memory, and a restart forgets it.
 */
@Service
class Reports {

    private static final Logger LOG = LoggerFactory.getLogger(Reports.class);
    private static final String WORKING = "still working";

    /** Another report is being made. */
    static final class BusyException extends RuntimeException {
        BusyException() {
            super("one report at a time: another one is being made");
        }
    }

    record Started(String report, String run) { }

    private final Runs runs;
    private final List<Rival> rivals;
    private final AtomicReference<String> working = new AtomicReference<>();
    private final Map<String, List<String>> said = new ConcurrentHashMap<>();

    Reports(Runs runs, ObjectProvider<Rival> rivals) {
        this.runs = runs;
        this.rivals = rivals.orderedStream().toList();
    }

    /** @throws BusyException while another report is being made; nothing is started then */
    Started start(Version version, Asked asked, List<Question> list) {
        Rival rival = rivals.stream().filter(one -> one.version() == version).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("this version isn't there"));
        Run run = runs.start();
        String id = run.id();
        begin(id, () -> ask(rival, asked, list, run));
        return new Started(id, run.id());
    }

    Optional<String> text(String id) {
        return Optional.ofNullable(said.get(id)).map(lines -> String.join("\n", lines)
                + (id.equals(working.get()) ? "\n" + WORKING : "") + "\n");
    }

    private void begin(String id, Runnable work) {
        if (!working.compareAndSet(null, id)) {
            throw new BusyException();
        }
        try {
            Thread.startVirtualThread(() -> {
                try {
                    work.run();
                } catch (Throwable mistake) { // ours: its text may hold what a page or a library says
                    LOG.error("report {} broke off: {}", id, mistake.getClass().getSimpleName());
                } finally {
                    working.set(null);
                }
            });
        } catch (Throwable notStarted) { // nobody would ever end it
            working.set(null);
            throw notStarted;
        }
    }

    // ── The versions to compare with ─────────────────────────────────

    private void ask(Rival rival, Asked asked, List<Question> list, Run run) {
        List<String> lines = new CopyOnWriteArrayList<>();
        said.put(run.id(), lines);
        if (list.isEmpty()) {
            lines.addAll(orWhyNot(() -> rival.answer(asked, run).orElseThrow()));
        }
        for (Question question : list) {
            lines.add(question.text());
            lines.addAll(orWhyNot(() -> rival.answer(question, asked, run)));
        }
    }

    private static List<String> orWhyNot(Supplier<Answer> answer) {
        try {
            return answer.get().lines();
        } catch (LimitException limit) {
            return List.of("Stopped by a limit of ours: " + limit.getMessage());
        } catch (ModelException outage) {
            return List.of("No answer: " + outage.getMessage());
        }
    }
}
