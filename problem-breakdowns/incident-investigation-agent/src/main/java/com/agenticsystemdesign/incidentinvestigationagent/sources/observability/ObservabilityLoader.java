package com.agenticsystemdesign.incidentinvestigationagent.sources.observability;

import com.agenticsystemdesign.incidentinvestigationagent.catalog.Catalog;
import com.agenticsystemdesign.incidentinvestigationagent.catalog.ServiceInfo;
import com.agenticsystemdesign.incidentinvestigationagent.world.Realm;
import com.agenticsystemdesign.incidentinvestigationagent.world.ScenarioMaterializer;
import com.agenticsystemdesign.incidentinvestigationagent.world.StartedIncident;
import com.agenticsystemdesign.incidentinvestigationagent.world.World;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldClock;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldRows;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldRows.LogRow;
import com.agenticsystemdesign.incidentinvestigationagent.world.WorldRows.MetricRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

/**
 * Plays each live incident into Prometheus and Loki, labelled with its realm (a demo start gets a fresh live world):
 * when one starts, every sample and line up to now; then, every few seconds, the rows that came due (the incident keeps
 * happening while it is investigated). Nothing is pushed before its time, so the systems hold only what has happened.
 * The same rows as the fake world's ({@link ScenarioMaterializer} is deterministic). A system that isn't ready keeps
 * its rows for the next feed; a request it refuses (4xx other than 429) is logged and dropped.
 *
 * <p>Laptop stand-in: in production the services write their own metrics and logs; here the pending rows live in
 * memory, so a restart of the app stops the feed of an incident already running.
 */
class ObservabilityLoader {

    private static final Logger log = LoggerFactory.getLogger("harness");
    private static final int BATCH = 1000;

    private final World world;
    private final Prometheus prometheus;
    private final Loki loki;
    private final Catalog catalog;
    private final WorldClock clock;
    /** Rows not yet due, per live realm. */
    private final Map<String, Pending> pending = new LinkedHashMap<>();

    private record Pending(List<MetricRow> metrics, List<LogRow> logs) { }

    ObservabilityLoader(World world, Prometheus prometheus, Loki loki, Catalog catalog, WorldClock clock) {
        this.world = world;
        this.prometheus = prometheus;
        this.loki = loki;
        this.catalog = catalog;
        this.clock = clock;
    }

    /** Eval realms are never pushed: they replay frozen fake snapshots. */
    @EventListener
    public void incidentStarted(StartedIncident incident) {
        if (!Realm.isLive(incident.realm())) {
            return;
        }
        WorldRows rows = ScenarioMaterializer.incident(world.scenario(incident.scenario()), incident.alertAt());
        synchronized (this) {
            Pending p = pending.computeIfAbsent(incident.realm(),
                    r -> new Pending(new ArrayList<>(), new ArrayList<>()));
            p.metrics().addAll(rows.metrics());
            p.metrics().sort(Comparator.comparing(MetricRow::ts));
            p.logs().addAll(rows.logs());
            p.logs().sort(Comparator.comparing(LogRow::ts));
        }
        feed();
    }

    @Scheduled(fixedDelayString = "${agent.sources.feed-every}")
    public synchronized void feed() {
        Instant now = clock.now();
        pending.forEach((realm, p) -> {
            push("Prometheus", p.metrics(), MetricRow::ts, now, batch -> prometheus.push(realm, batch, this::job));
            push("Loki", p.logs(), LogRow::ts, now, batch -> loki.push(realm, batch));
        });
    }

    private <T> void push(String system, List<T> pending, Function<T, Instant> ts, Instant now,
                          Consumer<List<T>> send) {
        int due = 0;
        while (due < pending.size() && !ts.apply(pending.get(due)).isAfter(now)) {
            due++;
        }
        while (due > 0) {
            List<T> batch = pending.subList(0, Math.min(BATCH, due));
            int n = batch.size();
            try {
                send.accept(List.copyOf(batch));
            } catch (HttpClientErrorException e) {
                if (e.getStatusCode().value() == 429) {
                    log.info("{} is rate limiting; {} rows wait for the next feed", system, due);
                    return;
                }
                log.warn("{} refused {} rows: {}", system, n, e.getMessage());
            } catch (RestClientException e) {
                log.info("{} is not ready ({}); {} rows wait for the next feed", system, e.getMessage(), due);
                return;
            }
            batch.clear();
            due -= n;
        }
    }

    private String job(String service) {
        return catalog.service(service).map(ServiceInfo::metricsJob).orElse(service);
    }
}
