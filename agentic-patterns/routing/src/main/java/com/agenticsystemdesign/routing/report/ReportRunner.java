package com.agenticsystemdesign.routing.report;

import com.agenticsystemdesign.routing.desk.FrontDesk;
import com.agenticsystemdesign.routing.report.RoutingReport.Outcome;
import com.agenticsystemdesign.routing.route.RouteDecision;
import com.agenticsystemdesign.routing.route.RouteRegistry;
import com.agenticsystemdesign.routing.run.Run;
import com.agenticsystemdesign.routing.run.Runs;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Routes every message of a labelled set. Only the decision is made: no handler runs, so nothing can change. */
@Component
public class ReportRunner {

    /**
     * The router's prompt may be changed after a report over {@code TUNING}. No {@code HELDOUT} message was sent to a
     * model before the prompt was final (but the same author wrote both, see the README).
     */
    public enum Split { TUNING, HELDOUT }

    private final FrontDesk frontDesk;
    private final RouteRegistry registry;
    private final Runs runs;
    private final JsonMapper json;

    public ReportRunner(FrontDesk frontDesk, RouteRegistry registry, Runs runs, JsonMapper json) {
        this.frontDesk = frontDesk;
        this.registry = registry;
        this.runs = runs;
        this.json = json;
    }

    public RoutingReport run(Split split, boolean forced) {
        return RoutingReport.of(registry, cases(split).stream().map(labelled -> route(labelled, forced)).toList());
    }

    private Outcome route(RoutingCase labelled, boolean forced) {
        Run run = runs.start();
        long start = System.nanoTime();
        RouteDecision decision = frontDesk.decide(run, labelled.message(), null, forced);
        long ms = (System.nanoTime() - start) / 1_000_000;
        return new Outcome(labelled, decision, run.totals().calls() == 0 ? OptionalLong.empty() : OptionalLong.of(ms),
                run.totals().costUsd());
    }

    List<RoutingCase> cases(Split split) {
        try (InputStream in = new ClassPathResource("report/" + split.name().toLowerCase(Locale.ROOT)
                + ".json").getInputStream()) {
            return List.of(json.readValue(in, RoutingCase[].class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
