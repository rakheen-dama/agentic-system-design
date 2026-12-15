# Deep dive: the observability switch

Component 2 (sources), its second adapter.
Code: the [`sources.observability`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/)
package ([`ObservabilityConfig`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilityConfig.java),
[`ObservabilityLoader`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilityLoader.java),
[`Prometheus`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/Prometheus.java),
[`Loki`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/Loki.java),
[`ObservabilitySources`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilitySources.java)),
the port it plugs into ([`SourcesFactory`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/SourcesFactory.java),
[`FakeSourcesFactory`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/FakeSourcesFactory.java),
[`FakeSources`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/FakeSources.java)),
the event that feeds it ([`StartedIncident`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/StartedIncident.java),
published by [`World.startIncident`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/world/World.java)),
[`compose.yaml`](../../compose.yaml)'s `observability` profile, the config files in
[`observability/`](../../observability/), and `agent.sources` in
[`application.yaml`](../../src/main/resources/application.yaml).

By default every source is fake: tables in schema `world`, read with SQL. With `AGENT_SOURCES=observability`, a live
investigation reads its **metrics from Prometheus and its logs from Loki**, through each system's own query API. Errors,
changes and code stay fake in both modes, and evals always replay frozen fake snapshots. The app plays each live
incident into the two systems as it unfolds: everything up to now when it starts, then the rows that came due every 5
seconds. The guarantees of the fake sources carry over unchanged. Reads hold a READ credential, injected faults still
apply, nothing after the realm's clock is read, and a read error (a transport error, a timeout, an unreadable answer) is
UNAVAILABLE, never an empty result. Data that never arrived is another matter: a batch the systems refused, or a window
of only `NaN` samples, reads as "no samples", and the systems trail the tables by up to one feed. A Spring `@Primary`
bean makes the switch, and only for live realms.

## The problem

The fake sources prove the harness. They don't prove that the harness can talk to the systems an on-call engineer
actually queries. Real systems differ from a table in ways that matter to an agent:
- **Their query semantics aren't SQL's.** A Prometheus range query returns evaluated points on a step grid, not
  stored samples. Loki caps a query at 5,000 lines, treats `end` as exclusive and answers newest-first by default.
  A harness that reads them naively gets different numbers than it would from the same data in a table.
- **They fail differently.** A timeout, a 5xx, a proxy's HTML error page, a `NaN` sample. If any of these turns into
  "no samples" or "0 lines", the agent concludes that a service was quiet when its telemetry was simply missing.
- **They don't take history easily.** An incident here starts with two hours of history before the alert.
  Prometheus refuses samples older than its head block allows, and Loki refuses a line older than its stream's newest
  minus an hour and silently drops a repeated line at the same timestamp.
- **Switching must not weaken a guarantee.** The READ-only boundary, the injected faults, the as-of clock and, above
  all, the evals' no-hindsight guarantee were built against the fake world. A second adapter is a second place to
  break each of them.

## The design

### What changes and what doesn't

| Source | Fake mode | Observability mode, live realm | Any eval realm (`case-*`) |
|---|---|---|---|
| Metrics | `world.metric_samples` | Prometheus (`/api/v1/query`, range selector) | `world.metric_samples` of the snapshot |
| Logs | `world.log_lines` | Loki (`/loki/api/v1/query_range`, `/loki/api/v1/query`) | `world.log_lines` of the snapshot |
| Errors, changes, commits, repo files | `world.*` | `world.*` (delegated to `FakeSources`) | `world.*` of the snapshot |
| Credential and faults | `FakeSources.open` | `FakeSources.open`, called first | `FakeSources.open` |
| Clock bound | `ts <= asOf` in SQL | the query's end is `min(to, asOf)` | `ts <= asOf`, `asOf` = cutoff |

The plan (§0) scoped the switch to metrics and logs, the two sources with an open-source stack a laptop runs well.
An error tracker, a deploy system and a code host would each need a product-specific stand-in. The tools, the result
shaping, the evidence store and everything the model sees are the same in both modes, because they sit above the
`Sources` interface.

### Why evals stay on frozen fake snapshots

The evals' guarantee is structural: a case realm holds no row after its cutoff, so the fix isn't filtered out, it
is absent ([evals and learning](evals-and-learning.md)). On the fake world that is one `INSERT ... SELECT ... where
ts <= :cutoff` per table in one transaction (`World.snapshot`), proven for every scenario by `ScenarioSnapshotTest`.
Prometheus and Loki give no such cut. The equivalent would be pushing a second, cut copy of each case under its own
label, and the seeded alert sits on 2026-01-05: far older than the live samples the same Prometheus holds, and
outside the 3-hour out-of-order window it accepts here.
Grading also needs the same data on every run, which the deterministic materializer gives the fake tables.

Two places enforce it, so neither alone has to be right:
- `ObservabilityConfig`'s factory gives a realm `ObservabilitySources` only if `Realm.isLive(realm.id())` (`live` or
  `live-...`). A `case-*` realm gets plain `FakeSources`.
- `ObservabilityLoader.incidentStarted` returns at once for a non-live realm. `Replays.prepare` calls
  `World.startIncident` on a `staging-*` realm, which publishes a `StartedIncident` that is ignored here, so nothing
  of a replay ever reaches Prometheus or Loki.

A feedback case from an investigation that ran in observability mode is still cut from the fake tables of its live
realm (`Learning.promote` → `World.snapshot`). Those tables hold the same rows that were pushed, because both come
from the same deterministic `ScenarioMaterializer.incident`.

### The compose profile

| Service | Image | Host port | Config | Notes |
|---|---|---|---|---|
| `prometheus` | `prom/prometheus:v3.17.0` | 127.0.0.1:29090 | [`observability/prometheus.yml`](../../observability/prometheus.yml): `storage.tsdb.out_of_order_time_window: 3h`, scrapes nothing | `command` repeats `--config.file` and `--storage.tsdb.path` and adds `--web.enable-otlp-receiver`; healthcheck on `/-/ready` |
| `loki` | `grafana/loki:3.7.11` | 127.0.0.1:23100 | [`observability/loki.yaml`](../../observability/loki.yaml): the image's own local config (auth off, filesystem, tsdb v13) with `analytics.reporting_enabled: false` | Distroless, so no healthcheck; `/ready` takes about 15 s, and the loader retries until it answers |

Both are in compose profile `observability`, which `spring.docker.compose.profiles.active: ${AGENT_SOURCES:fake}`
activates together with the property `agent.sources.mode: ${AGENT_SOURCES:fake}`. Both carry
`org.springframework.boot.ignore: true`: Spring Boot has no service connection for them, so the app reads
`agent.sources.prometheus-url` and `loki-url`. Ports follow the repo's "prefix with 2" rule and were checked against
every compose file in both repos (the sibling repo has 9090-9096). The flags and the window come from the research
notes in [`tasks/incident-investigation-agent-plan.md` §6](../../../../tasks/incident-investigation-agent-plan.md#6-research-for-wp-o-2026-12-14-from-docs-and-source-at-the-pinned-tags):
overriding `command` drops the image's defaults, and without the window "samples older than the newest minus an hour
are rejected as out of bounds".

### Ingestion: the incident keeps happening

```mermaid
sequenceDiagram
  participant D as DemoController
  participant W as World
  participant L as ObservabilityLoader
  participant P as Prometheus
  participant K as Loki
  D->>W: startInNewLiveRealm(scenario, now)
  W->>W: write T-120..T+60 rows to world tables
  W-->>L: StartedIncident event
  L->>L: materialise the same rows, sort into pending
  L->>P: OTLP gauges with ts ≤ now, 1,000 per request
  L->>K: JSON push of lines with ts ≤ now, oldest first
  loop every 5 s
    L->>P: samples that came due
    L->>K: lines that came due
  end
```

**The trigger.** `World.startIncident` publishes a `StartedIncident` after writing the rows. It is published in both
modes. In fake mode nothing listens, and in observability mode `ObservabilityLoader.incidentStarted` re-materialises
the same rows with `ScenarioMaterializer.incident` and adds them to an in-memory pending list per realm, sorted by
time. Each demo start is its own realm (`live-<epoch millis>-<4 random hex digits>`, named by `Realm.newLive` when
`DemoController` calls `World.startInNewLiveRealm`), so its `realm` label keeps incidents apart in both systems. Two
starts in the same second (or under a pinned clock, at the same instant) still get different realms, and the start
refuses a name that already holds an incident (under a per-name advisory lock) rather than reuse it. Webhook alerts
land in the newest live realm (`World.currentLiveRealm`: latest alert time, then latest start).

**The feeder.** `feed()` runs when an incident starts (on the publisher's thread: the event is synchronous) and then
on `@Scheduled(fixedDelayString = "${agent.sources.feed-every}")` (5 s). For each realm it counts the pending rows
with `ts <= WorldClock.now()`, then sends them oldest first in batches of 1,000. Nothing is pushed before its time:
the systems hold only what has happened, and Prometheus would refuse a sample more than 10 minutes in the future
anyway (plan §6). The pending lists change only under the loader's lock (`feed` is `synchronized`, and so is the
block that adds a new incident's rows). A sent batch is cleared from pending. On failure:

| Answer | What the loader does |
|---|---|
| 429 | Stop; every due row waits for the next feed |
| Another 4xx | Log it and drop the batch: a request the system refuses would otherwise block the queue forever |
| Connection refused, timeout, 5xx | Stop; rows wait for the next feed (Loki's first ~15 s) |

**Prometheus: OTLP JSON gauges.** [`Prometheus.push`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/Prometheus.java)
posts `{"resourceMetrics": [...]}` to `/api/v1/otlp/v1/metrics`: one resource per metrics job (attribute
`service.name` = the catalog's `metrics_job`, which Prometheus turns into `job`), one gauge per series, and each data
point carrying `timeUnixNano`, `asDouble` and the attributes `realm` and `service`, which become labels. No new
dependency is needed: the payload is a `Map` written by Jackson. Two details from the research notes:
- **The content type must be exactly `application/json`.** A charset parameter is a 400, so the body is sent as bytes
  (`json.writeValueAsBytes`), which keeps Spring from adding one.
- **Gauges without units.** The default OTLP translation appends unit and `_total` suffixes. A unitless gauge keeps
  its name, so the series is called what the catalog and the fake world call it.

**Loki: JSON push.** [`Loki.push`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/Loki.java)
posts `{"streams": [{"stream": {stream, level, realm}, "values": [["<ns>", line], ...]}]}` to
`/loki/api/v1/push`, nanosecond timestamps as strings. Two of Loki's rules shape it:
- **Oldest first, because of the one-hour rule.** Loki refuses a line older than its stream's newest line minus an
  hour (`max_chunk_age / 2`). The loader sorts pending lines by time and sends due batches in order, so within a stream
  every line is newer than the last. Two hours of history go in on the first push, oldest first.
- **Distinct nanoseconds for lines in the same millisecond.** Loki keeps one entry per stream, timestamp and text, and
  drops a repeat silently. The materializer's times are milliseconds, and a scenario's repeated template lines can
  collide. `Loki.push` keeps `lastNs` and moves a timestamp that is not after it (and within a millisecond of it) to
  `lastNs + 1`. Without that, counts in Loki would drift below the fake table's.

### Reads

[`ObservabilitySources`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilitySources.java)
implements the same `Sources` interface as `FakeSources`. Every read starts with `fake.open(kind)`: the worker's READ
credential is checked against `world.credentials` and the realm's injected fault against `world.source_faults`, before
any HTTP call. A refused credential throws `CredentialRefusedException`, and a faulted source throws
`SourceUnavailableException`, as in fake mode. `open` returns the realm's clock, and the window's end becomes
`min(to, asOf)`. A window that ends before it begins returns nothing without a request.

**Metrics: a range selector, not `query_range`.** [`Prometheus.samples`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/Prometheus.java)
sends an instant query to `/api/v1/query`:

```text
{__name__="http_error_ratio", job="checkout", realm="live-<millis>-<suffix>"}[<to - from + 1>ms]   evaluated at time = to
```

A range selector evaluated at `to` returns the samples stored in `(to - range, to]`, exactly as they were written, so
the range is one millisecond longer than the window to make it `[from, to]`. A `query_range` call would instead
evaluate the selector at every step and report, at each step, the latest sample within the lookback window. The points
would land on the step grid rather than at the sample times, and a series that stopped would look flat until the
lookback ran out. The fake source returns stored samples, and the shaped summary (onset, peak, "changed at T-6")
must come out the same from both. Label values go through `Prometheus.quote`, which escapes `\` and `"`.

**Non-finite samples are dropped.** Prometheus writes values as strings and may write `NaN`, `+Inf` or `-Inf`.
`Prometheus.samples(JsonNode)` keeps only finite values (`Double.isFinite`; `+Inf` doesn't parse in Java and is
dropped too), so a window holding only those reads "no samples", never a summary whose max is `NaN`. This was a
CodeRabbit finding, guarded by `PrometheusSamplesTest`.

**Logs: `query_range`, forward, paged.** `Loki.query` builds the LogQL selector
`{stream="checkout", realm="...", level=~"(?i)ERROR|..."} |~ "(?i)<contains, regex-escaped>"`. A level matches every
spelling of it (`LogLevel.spellings`, so WARN finds Postgres's WARNING), and `contains` is a case-insensitive literal.
`ObservabilitySources.logs` then:
- reads `/loki/api/v1/query_range` with `direction=forward`, so pages run oldest first, as the fake's SQL does;
- ends at `nanos(end) + 1`, because Loki's `end` is exclusive and the window's isn't;
- pages past Loki's 5,000-line cap (`Loki.MAX_LINES`): while a page came back full and the tool's limit isn't
  reached, it asks again from the last line's timestamp + 1 ns. The distinct nanoseconds from the push make that
  step skip nothing;
- counts only when the limit cut the read: `sum(count_over_time(<query> [<range> ms]))` at the window's end, with
  the range rounded up to whole milliseconds. The page reports `total = max(lines read, count)` and `more = total >
  lines read`, so the result shaper can declare truncation as it does in fake mode.

**Any failure is UNAVAILABLE.** `ObservabilitySources.ask` wraps each read. A `RestClientException` (connection
refused, timeout, 4xx, 5xx) becomes `SourceUnavailableException("Prometheus did not answer: ...")`. Any other runtime
exception, such as a 200 carrying a proxy's HTML page that doesn't parse as JSON, becomes
`"... answered something unreadable"`. The HTTP clients use a JDK `HttpClient` with connect and read timeouts of
`agent.sources.timeout` (10 s). The tool layer turns the exception into an UNAVAILABLE outcome flagged on its
evidence (see [tools and evidence](tools-and-evidence.md)), so a Loki that is down can never read as "0 lines".

### The factory switch

```mermaid
flowchart LR
  T["ReadTools / HeadStart /<br/>verifier tools"] --> F{"SourcesFactory<br/>@Primary in observability mode"}
  F -- "live or live-*" --> O["ObservabilitySources"]
  F -- "case-*, other realms" --> FS["FakeSources"]
  O -->|"open: credential, fault, clock"| FS
  O -->|metrics| P[("Prometheus")]
  O -->|logs| K[("Loki")]
  O -->|"errors, changes, code"| FS
  FS --> DB[("schema world")]
```

[`ObservabilityConfig`](../../src/main/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilityConfig.java)
is `@ConditionalOnProperty(prefix = "agent.sources", name = "mode", havingValue = "observability")`. Without the
property none of its beans exist, no scheduler is enabled (`@EnableScheduling` sits on this class), and
`FakeSourcesFactory` is the only `SourcesFactory`. With it, a `@Primary` `SourcesFactory` lambda wins every injection
point. It wraps `fake.forRealm(realm)` in `ObservabilitySources` for live realms and returns `fake.forRealm(realm)`
for any other. `FakeSourcesFactory` remains the only place the READ credential is handed out, and the observability
adapter borrows it through the wrapped `FakeSources`.

## Invariants and what enforces them

| Invariant | Mechanism |
|---|---|
| Evals never read Prometheus or Loki | The factory routes only `Realm.isLive` realms to `ObservabilitySources`; the loader ignores non-live `StartedIncident`s |
| Observability mode reads the same data as fake mode, when ingestion succeeds | Both are fed by the deterministic `ScenarioMaterializer.incident`; H4 compares the headlines. Not when a push fails: a batch refused with a non-429 4xx is dropped while the fake rows remain, and the feeder lags the tables by up to one feed interval (5 s) plus ingestion |
| Nothing is in the systems before it happened | The feeder pushes only rows with `ts <= WorldClock.now()` |
| No read goes past the realm's clock | `end = min(to, fake.open(kind))` for both systems |
| The worker can only read | `fake.open` checks the READ credential before any HTTP call; `Prometheus` and `Loki` have no write path but the loader's push, which the tools never reach |
| Injected faults still apply | `fake.open` checks `world.source_faults` first |
| A read error is never an empty result | `ask` maps `RestClientException` (transport errors, timeouts of 10 s) and any unreadable answer to `SourceUnavailableException`. This covers only errors `ask` sees: a window of only `NaN` samples (filtered out) or of rows from a dropped batch reads as "no samples" |
| A metric summary is never NaN | Non-finite samples dropped in `Prometheus.samples` |
| No log line is lost to Loki's dedupe | Distinct nanoseconds per push (`Loki.lastNs`) |
| A long log read isn't silently capped at 5,000 | Paging by last timestamp + 1 ns; a count when the tool's limit cut the read |
| Incidents don't mix | A `realm` label on every series and stream; one realm per demo start |

## Races and failure cases

| Sequence | What happens | Why it's safe |
|---|---|---|
| The app starts before Loki is ready (~15 s) | Pushes fail; due rows wait for the next feed; a read meanwhile is UNAVAILABLE | `RestClientException` → wait; `ask` → UNAVAILABLE |
| A read lands between two feeds | Up to 5 s of due rows (plus ingestion lag) aren't in the systems yet; fake mode would show them | The read is still correct as of what was pushed; the window is honest, just shorter |
| Loki or Prometheus answers 429 | The feed stops for this round; nothing is dropped | 429 handled before other 4xx |
| A batch is refused with another 4xx (e.g. a line too far behind) | Logged at WARN and dropped; later batches go on | A refused batch would otherwise block every later row |
| Loki stops mid-investigation | The next log read is UNAVAILABLE, flagged on its evidence | `ask`; H4 stops the container and checks |
| Prometheus answers 200 with an HTML page | UNAVAILABLE ("answered something unreadable") | The catch-all in `ask` |
| A window holds only `NaN` samples | "no samples" | Dropped in `Prometheus.samples` |
| A query matches more than 5,000 lines | Read in pages up to the tool's limit; the total comes from a count | `ObservabilitySources.logs` paging |
| Several identical lines share a millisecond | Each gets its own nanosecond | `Loki.push` |
| A start and a scheduled feed race | They run one after the other | Both `synchronized` on the loader |
| A second demo start a minute (or a millisecond) later | New realm, new label; the first incident's series continue alongside | `Realm.newLive` (millis + random suffix); `World.startInNewLiveRealm` refuses a realm that holds an incident; hardening `NewLiveRealmTest` |
| An eval run in observability mode | Replays read fake snapshots only | The factory and the loader both skip non-live realms |
| A source's credential is refused | `CredentialRefusedException` before any HTTP call | `fake.open` first |

## Tests that prove it

| Test | Shows |
|---|---|
| H4 [`theSameIncidentReadsAlikeFromPrometheusAndLoki`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/ObservabilityModeTest.java) | Prometheus and Loki in containers (compose's image tags, the module's two config files), the app in observability mode, the world clock pinned to the wall clock (both systems refuse samples far from it). `checkout-timeout` started 10 min ago in `live` (pushed T-120..T+10) and in a fake realm. Through the real tool runner: `query_metrics` headlines match and say "changed at T-6"; `search_logs` over T-120..T+20 (5,033 lines, past Loki's cap, so it pages) matches with "lines in 6 groups"; a level + case-insensitive filter matches; after `clock.advance(2 min)` and `loader.feed()`, the newly due errors (T+9..T+12) match. Then `LOKI.stop()`: the next `search_logs` is UNAVAILABLE and doesn't say "0 lines". Skipped without Docker |
| [`nonFiniteSamplesAreDroppedAndAWindowOfThemHasNone`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/sources/observability/PrometheusSamplesTest.java) | A matrix with `NaN`, `+Inf` and `-Inf` keeps only the two finite samples; one of only `NaN` has none; `MetricSummary.format(NaN)` doesn't throw |
| H3 [`SourceDownTest`](../../src/hardeningTest/java/com/agenticsystemdesign/incidentinvestigationagent/tools/SourceDownTest.java) | The UNAVAILABLE contract, in fake mode, that the observability adapter keeps |

H4 compares each result's first line, the headline the shaper builds (counts, groups, onset, window). It doesn't
compare the groups' full text. It also doesn't cover injected faults or a refused credential in observability mode.
Both go through `fake.open`, which H3 and C2 exercise in fake mode.

## Measured

The README records no live run in observability mode: its [observed run notes](../../README.md#observed-run-notes)
and [replay evals](../../README.md#replay-evals) are all in fake mode (evals can only be). What is shown is
equivalence: H4's headlines agree between the two modes on `checkout-timeout`, including a 5,033-line read that pages.
Query latency, ingestion lag and Loki's behaviour under load are not measured here.

## Known limits and the production gap

- **The feeder lives in memory.** The pending rows are a map in `ObservabilityLoader`. A restart of the app stops
  feeding an incident already running, and from then on its newest windows read as "no samples" or few lines. In fake
  mode the same rows would still be there.
- **Loki refuses a rerun within the hour** (README, Known limits). Starting the same scenario again within an hour
  pushes lines older than the stream's newest minus an hour. Loki applies that rule per stream, and each demo start
  now gets its own `realm` label, so this should only bite a rerun into the same realm (the fixed `live` realm, as H4
  uses). That was not re-tested after realms per start were added.
- **Post-incident rows are never pushed.** `World.resolveIncident` writes the fix, revert and postmortem rows to the
  tables and publishes no event. In the app it is only called by `Replays.prepare` on a staging realm, so a live
  incident's recovery never reaches Loki.
- **`lastNs` is one counter for every stream and realm.** It only moves a line that collides within a millisecond of
  the previous one. After a restart it starts at 0 again.
- **Errors, changes and code are always fake.** Sentry, the deploy system and the code host have no stand-in.
- **One label per demo start.** `realm` would be a high-cardinality label in production. Here it is what keeps demo
  incidents apart, and production has one world.
- **No auth, no TLS.** Loki runs with `auth_enabled: false`, Prometheus with no auth, both bound to 127.0.0.1.
- **Production gap.** Production services export their own telemetry through scrape configs or OpenTelemetry
  collectors. Nobody replays history into Prometheus, and retention, not a 3-hour window, bounds what is readable.
  The worker would hold read-only, per-tenant service accounts from a secrets manager. It would face query costs,
  rate limits and label-cardinality limits these containers never impose, and an archive of telemetry for replay
  evals that outlives retention. See [Laptop vs production](../../README.md#laptop-vs-production).

Primary docs: Prometheus,
[Using Prometheus as your OpenTelemetry backend](https://prometheus.io/docs/guides/opentelemetry/) and
[Configuration](https://prometheus.io/docs/prometheus/latest/configuration/configuration/) (the TSDB's out-of-order
window); Grafana Loki, [Loki HTTP API](https://grafana.com/docs/loki/latest/reference/loki-http-api/) (push and
query_range); OpenTelemetry, [OTLP specification](https://opentelemetry.io/docs/specs/otlp/). Each was checked against
the pinned image tags in the plan's §6 research notes.

Built in more depth in [tools and evidence](tools-and-evidence.md) (shaping, UNAVAILABLE vs empty, evidence) and in
[evals and learning](evals-and-learning.md) (why a replay needs a snapshot). Distributed observability itself is
outside this repo's scope.
