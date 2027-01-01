# Agentic patterns: the catalogue

One module per pattern, each a small reference build under `agentic-patterns/<slug>/`. A core concept covers a whole
subsystem and a problem breakdown assembles a whole product; a pattern module isolates **one control structure** and
the guarantee it owns. This file says what each module is for before it is planned. Component maps and demo scripts are
agreed per module, in `tasks/patterns/<slug>-plan.md` (13–18: `tasks/course-modules/<slug>-plan.md`); [the process](../tasks/patterns/PROCESS.md) has the stages, the
review checklist, the size budget and the ports (13–18: [the course handover](../tasks/course-modules/HANDOVER.md)).

The list of patterns comes from *Agentic Design Patterns* by Antonio Gulli (Springer), except the quarantined reader (14),
code execution (15) and the ambient agent (17), which we added. The descriptions, components and failures below are our
own; the modules are built from primary sources (Anthropic's "Building effective agents", the original papers, the MCP and
A2A specifications).

## Modules, in the proposed build order

| # | Pattern | Slug | Infrastructure | Status |
|---|---|---|---|---|
| 1 | [Routing](#1-routing) | [`routing`](routing) | none | 🧪 built, live-run on qwen3.5:4b |
| 2 | [Parallelization](#2-parallelization) | [`parallelization`](parallelization) | none | 🧪 built, live-run on qwen3.5:4b |
| 3 | [Reflection](#3-reflection) | [`reflection`](reflection) | none | 🧪 built, live-run on qwen3.5:4b |
| 4 | [Planning and prioritization](#4-planning-and-prioritization) | [`planning`](planning) | none | 🧪 built, live-run on qwen3.5:4b |
| 5 | [Goal monitoring](#5-goal-monitoring) | [`goal-monitoring`](goal-monitoring) | none | 🧪 built, live-run on qwen3.5:4b |
| 6 | [Resource-aware optimization](#6-resource-aware-optimization) | [`resource-aware-optimization`](resource-aware-optimization) | none | 🧪 built, live-run on qwen3.5:4b |
| 7 | [Guardrails](#7-guardrails) | [`guardrails`](guardrails) | none | 🧪 built, live-run on qwen3.5:4b |
| 8 | [Exception handling and recovery](#8-exception-handling-and-recovery) | [`exception-handling-recovery`](exception-handling-recovery) | Temporal | 🧪 built, live-run on qwen3.5:4b |
| 9 | [Human-in-the-loop](#9-human-in-the-loop) | [`human-in-the-loop`](human-in-the-loop) | Temporal, Postgres | 🧪 built, live-run on qwen3.5:4b |
| 10 | [MCP](#10-mcp) | [`mcp`](mcp) | none | 🧪 built, live-run on qwen3.5:4b |
| 11 | [A2A](#11-a2a) | [`a2a`](a2a) | none | 🧪 built, live-run on qwen3.5:4b |
| 12 | [GUI agent](#12-gui-agent) | [`gui-agent`](gui-agent) | none (Node 24 and Playwright's Chromium for the driver, its CI job and the demo) | 🧪 built, live-run on qwen3.5:4b |
| 13 | [Prompt chaining](#13-prompt-chaining) | [`prompt-chaining`](prompt-chaining) | none | 🧪 built, live-run on qwen3.5:4b |
| 14 | [Quarantined reader](#14-quarantined-reader) | [`quarantined-reader`](quarantined-reader) | none | 🧪 built, live-run on qwen3.5:4b |
| 15 | [Code execution](#15-code-execution) | [`code-execution`](code-execution) | Docker, for the sandbox | 🧪 built, live-run on qwen3.5:4b and Claude Haiku 5.5 |
| 16 | [Multi-agent coordination](#16-multi-agent-coordination) | [`multi-agent-coordination`](multi-agent-coordination) | none | 🧪 built, live-run on qwen3.5:4b and Claude Haiku 5.5 |
| 17 | [Ambient agent](#17-ambient-agent) | `ambient-agent` | Temporal, Postgres | planned |
| 18 | [Learning from feedback](#18-learning-from-feedback) | `learning-from-feedback` | none | planned |

"None" means the scripted model for tests and Ollama for the demo, with no `compose.yaml`.

**Why this order**

- **1–3, composing model calls:** the smallest modules, with no infrastructure. They settle how big a pattern module is.
- **4–6, steering a longer run:** planning uses parallel steps, goal monitoring uses reflection's independent check, and
  resource-aware optimization is routing by cost.
- **7–9, making it safe to act:** what may pass, what happens when a step fails, and who decides. 8 and 9 come together
  because both need Temporal.
- **10–12, reaching outside the process:** other people's tools, other people's agents and other people's screens. These
  need the guardrails and approvals from 7 and 9, and carry the newest dependencies.
- **13–18, added for the course:** built between the course's larger modules, in the order of
  [the course handover](../tasks/course-modules/HANDOVER.md), which numbers all 14 course modules its own way: match them
  by slug. 13 is the simplest pattern of all and opens the playlist.

Modules stand alone, so this is a teaching order, not a dependency: any of them can be built first.

**Components every module has**, not repeated below: the `ModelGateway` with `scripted` and `ollama` adapters, a budget
cap and a step limit, and a per-run trace.

## Composing model calls

### 1. Routing

- **Job:** classify a request once, then send it to the one handler built for it.
- **Failure the demo shows:** an ambiguous request is forced into the nearest route and gets a confident wrong answer.
  With the pattern, it goes to "clarify", and a route that can only read has no write tool to misuse.
- **Components:**
  - route registry (goal, examples, allowed tools and model settings per route);
  - rule router for the clear cases, before any model call;
  - model router whose schema only allows registered routes, plus `CLARIFY`;
  - dispatcher that gives a handler only its route's tools;
  - fallback for an unusable router answer;
  - routing report: a confusion matrix over a small labelled set.
- **Overlaps:** `support-agent` (a cheap route without write tools), `personal-assistant` (routing to open tasks, and
  asking), `context-engineering` (ROUTED tool definitions), `evals` (A/B router: splits traffic, not intent).
- **Infrastructure:** none.

### 2. Parallelization

- **Job:** run independent model calls at the same time, as sections of one task or as votes on one question, and
  combine the results by a rule.
- **Failure the demo shows:** one of five branches hangs and another fails, and the combined answer reads as if it were
  complete. With the pattern, the answer names the missing section.
- **Components:**
  - splitter (sections with no shared state, or N votes);
  - bounded fan-out on virtual threads, with a deadline per branch and one for the whole group;
  - budget shared by the branches, reserved before each call;
  - typed branch results: done, failed, timed out;
  - aggregator in code: merge by section, or majority with the split reported;
  - completeness check: a minimum number of branches, and gaps declared in the answer.
- **Overlaps:** `incident-investigation-agent` (parallel subagents under one budget), `evals` (judge votes), `rag`
  (parallel BM25 and vector search).
- **Infrastructure:** none. One local model may run concurrent calls one after another, so the module measures the
  speed-up on Ollama rather than assuming it.

### 3. Reflection

- **Job:** produce a draft, critique it against explicit criteria, and revise until it passes or stops improving.
- **Failure the demo shows:** a critic that shares the writer's context approves a wrong draft, and an open-ended loop
  makes a good draft worse. With the pattern, the critic sees only the task and the draft, and the best version is kept.
- **Components:**
  - generator;
  - code checks first (whatever can be verified without a model);
  - clean-context critic that returns typed findings, each quoting the draft;
  - reviser that gets only the findings;
  - version store that returns the best-scoring version, not the last;
  - stop rule: passed, no improvement, or the round cap;
  - lessons carried to the next attempt, as in Reflexion.
- **Overlaps:** `agents-and-harnesses` (independent verifier), `support-agent` (clean-slate policy judge),
  `incident-investigation-agent` (clean-context verifier), `evals` (judge calibration).
- **Infrastructure:** none.

## Steering a longer run

### 4. Planning and prioritization

- **Job:** turn a goal into an explicit plan of dependent steps, run them in priority order, and re-plan when the facts
  change.
- **Failure the demo shows:** the plan calls a tool that doesn't exist and has a cycle, then a step's result makes the
  remaining steps wrong and the agent carries on regardless. With the pattern, the first plan is rejected before
  anything runs, and the second is revised midway.
- **Components:**
  - planner that returns typed steps with dependencies, inputs and expected results;
  - plan validator in code (known tools, no cycles, inputs produced upstream, within budget);
  - prioritizer: the model labels urgency and importance, code computes the order, and waiting steps age so none starves;
  - executor that runs only steps whose dependencies are done;
  - step checker (expected result against actual);
  - re-planner that changes only unfinished steps, with a cap on revisions;
  - plan versions, so the run shows what changed and why.
- **Overlaps:** `agents-and-harnesses` (a loop without an explicit plan), `incident-investigation-agent` (delegating
  leads), `personal-assistant` (a workflow per task).
- **Infrastructure:** none. The plan lives in memory, and the README says what a crash loses.

### 5. Goal monitoring

- **Job:** hold a run to a measurable goal by checking progress from outside the agent, and stop, correct or escalate.
- **Failure the demo shows:** the agent reports "done" when it isn't, and in a second run stays busy while nothing
  improves. With the pattern, only the measurement closes the goal, and the stall is caught.
- **Components:**
  - goal contract: success criteria as code checks, constraints and a deadline, fixed before the run;
  - progress probe that reads the world's state, never the agent's claims;
  - progress ledger (one measurement per turn);
  - detectors for stalls, regressions and broken constraints;
  - intervention policy: refuse a claim, tell the measured gaps, undo, hand over;
  - completion gate that only the probe can open.
- **Overlaps:** `agents-and-harnesses` (hidden cases decide "done", repeat detection),
  `incident-investigation-agent` (soft and hard limits), `evals` (code graders over state). Reflection judges a draft's
  quality; this module judges a run's progress.
- **Infrastructure:** none.

### 6. Resource-aware optimization

- **Job:** spend the least money, time and context that still meets the quality a task needs.
- **Failure the demo shows:** every request takes the most expensive path, so the budget runs out halfway through the
  queue. With the pattern, easy requests stay cheap, hard ones escalate, and the run degrades in declared steps.
- **Components:**
  - price and latency table per tier;
  - difficulty estimate (signals in code first);
  - tier policy: cheapest tier likely to pass, given the remaining budget and deadline;
  - quality check that triggers escalation to the next tier;
  - budget ledger that reserves before each call;
  - degradation ladder (shorter context, no thinking, cached answer, honest refusal), reported in the reply;
  - cost-against-quality report per policy.
- **Overlaps:** `llm-fundamentals` (budgets, thinking on and off), `incident-investigation-agent` (a model per role),
  `support-agent` (cheap and strong routes), `context-engineering` (prefix caching).
- **Infrastructure:** none. Only one local model is loaded at a time (`CLAUDE.md`), so the tiers are `qwen3.5:4b` with
  thinking off, the same with thinking on, and opt-in Claude Haiku 5.5.

## Making it safe to act

### 7. Guardrails

- **Job:** check what goes into the model, what it asks to do and what comes out, with rules the model can't talk its
  way past.
- **Failure the demo shows:** an instruction hidden in a document makes the agent send private data out. With the
  pattern, each layer is switched off in turn, to show which one stops it and which ones don't.
- **Components:**
  - input checks (size, format, personal data redaction, scope);
  - wrapper that marks outside text as data;
  - clean-context classifier for what rules can't express, whose failure counts as a block;
  - action guard: deny by default, with arguments and destinations checked against policy;
  - output checks (leaked secrets, unsupported claims, schema);
  - decision log (layer, rule, verdict);
  - attack and benign sets that report both misses and false alarms.
- **Overlaps:** `personal-assistant` (untrusted wrapper, egress allowlist), `agents-and-harnesses` (tool policy),
  `incident-investigation-agent` (log injection), `support-agent` (policy judge), `llm-fundamentals` (grounding check).
- **Infrastructure:** none.

### 8. Exception handling and recovery

- **Job:** when a step fails, classify the failure and retry, work around it, undo what was done, or stop with the
  truth.
- **Failure the demo shows:** step three of a three-step booking fails for good, or the worker dies there, and the first
  two bookings stay behind while the agent says "all sorted". With the pattern, they are cancelled and the reply says so.
- **Components:**
  - error taxonomy (transient, the model's mistake, permanent, outcome unknown);
  - recovery policy per class, in code;
  - retries with backoff and an idempotency key;
  - circuit breaker and fallback tool, with the substitution reported;
  - error results the model can act on, with a repair limit;
  - compensation: an undo registered with each side effect, run in reverse order;
  - reconciler for unknown outcomes (read back before retrying);
  - closing report built from recorded state, not from the model.
- **Overlaps:** `agents-and-harnesses` (activity retries, worker crash), `support-agent` (idempotent refunds),
  `personal-assistant` (recovery plan, UNKNOWN outcomes), `llm-fundamentals` (gateway retries). Compensation is the part
  no module covers yet.
- **Infrastructure:** Temporal dev server. The undo has to survive a crash, and `CLAUDE.md` gives retries across crashes
  to a workflow engine.

### 9. Human-in-the-loop

- **Job:** pause at the decisions a person must own, show them exactly what they are deciding, and resume with their
  answer.
- **Failure the demo shows:** the proposal changes after the person approved it, and the old approval still goes
  through; meanwhile every trivial action asks, so people click yes without reading. With the pattern, the stale
  approval is refused and only risky actions ask.
- **Components:**
  - risk policy: act, act and notify, ask, or never;
  - proposal card with exact parameters, reason and consequences;
  - durable wait with a reminder, an expiry and a default of "no";
  - decision endpoint for people only: approve, edit, reject with a reason, take over;
  - approval bound to a hash of the proposal;
  - executor that runs an approved proposal once;
  - reviewer queue with claim and reassignment;
  - feedback report (edit and rejection rates per action) that tunes the policy.
- **Overlaps:** `agents-and-harnesses` (hash-bound approval), `personal-assistant` (permission broker),
  `support-agent` (customer card, hand-off to a rep), `evals` (review queue). The risk policy, the edit path and
  approval fatigue are what this module adds.
- **Infrastructure:** Temporal dev server (the wait) and Postgres (proposals and decisions).

## Reaching outside the process

### 10. MCP

- **Job:** offer tools and data to any agent through one protocol, and use other people's servers without trusting them.
- **Failure the demo shows:** a connected server changes a tool's description after it was approved, and a second server
  offers a tool with the same name. With the pattern, the changed tool is blocked until reviewed, and names can't
  collide.
- **Components (as built):**
  - a courier server over Streamable HTTP and an order server over stdio, both on the SDK's `modern` API;
  - the order server started by the host itself, with an empty environment (the SDK's launcher passes on everything);
  - a server connection that lists, compares and sends in one method, with `callOnce()`;
  - approvals: one exact definition on one server, by fingerprint (our id, the URL or command line with folder and
    variable names, every field of the definition); one mismatch, or a listing that can't be read, ends it;
  - a pinned toolbox: the model reads the approved copy, names prefixed by server;
  - result handling: cut at 4,000 characters, marked as outside text;
  - left out, with reasons in the README: input requests (the host declares none), authorization, resources and prompts.
- **Overlaps:** `context-engineering` (tool definitions' cost, loading on demand), `agents-and-harnesses` (tool policy),
  `personal-assistant` (vault, untrusted text). No module uses the protocol yet.
- **Infrastructure:** none. The servers are processes of this module.
- **Library:** `io.modelcontextprotocol.sdk:mcp` (see [SDK checks](#sdk-checks)).

### 11. A2A

- **Job:** let a caller (here an application with no model) find another team's agent, give it a task and follow it to an
  end it can vouch for, without seeing inside it.
- **Failure the demo shows:** the connection drops during a long remote task and the retry starts the work twice; then
  the remote agent reports success with a result that doesn't meet the request. With the pattern, the client picks the
  same task up again and checks the result itself.
- **Components:**
  - agent card (skills, endpoint, security) served by the remote agent;
  - remote agent: an `AgentExecutor` around its own loop, mapped to task states;
  - task store, with each task visible only to the caller that created it;
  - caller (no model): a partner directory from an allowlist, a card read for its address, streaming and skill;
  - task follower: stream, reconnect, poll, cancel;
  - duplicate-send guard on the message id;
  - `INPUT_REQUIRED`: cancelled and quoted (a relay is described, not built);
  - result check: a remote answer is outside data, validated before use.
- **Overlaps:** `agents-and-harnesses` and `incident-investigation-agent` (subagents inside one process and one trust
  boundary), `support-agent` (stream resume), `personal-assistant` (separate identities). No module crosses an
  organisation's boundary yet.
- **Infrastructure:** none. Two processes on two ports. The SDK's in-memory task store loses tasks on restart, which
  goes in "Laptop vs production".
- **Library:** `org.a2aproject.sdk` (see [SDK checks](#sdk-checks)).

### 12. GUI agent

- **Job:** operate an application that has no API by looking at the screen, acting, and looking again.
- **Failure the demo shows:** an order arrives by phone while the coordinator reads the card, the list moves down one
  row, and Playwright clicks the very button it saw, now in Mr Novak's row; the agent reports Mrs Okafor's meal
  cancelled. With the pattern, the press is refused in the page, the same row is found again and pressed, and a freshly
  loaded page shows it.
- **Components (as built):**
  - a browser driver in TypeScript with Playwright (`ts/`), one process and one Chromium per run, spoken to over
    stdin/stdout: open, look, press;
  - observation: numbered links, buttons and rows, each with the page's heading and its row; the list, not a
    screenshot, measured as the same choices for half the tokens;
  - a guard inside the page that checks every event of the press, on the window and on the button, against what the
    agent was shown (one function writes both);
  - verdicts where only "nothing delivered" allows a second press;
  - site rules in code: links free, a listed button asks a person, anything else never;
  - a card bound to the row and the day, taken once; a safe press that finds a moved row again;
  - proof from a freshly loaded page; an egress wall (a proxy that forwards nothing); a trace with a screenshot per look;
  - left out: typing, selecting and scrolling (one press shows the problem), and `done` as an action.
- **Overlaps:** `personal-assistant` (numbered elements parsed from HTML with jsoup, no scripts or layout; egress proxy;
  web form cards), `agents-and-harnesses` (a throwaway sandbox). A real rendered page is what this module adds.
- **Infrastructure:** no containers. The live demo needs Node and Playwright's Chromium, plus a small demo site served
  by the module.
- **TypeScript:** only the driver. The loop, gateway and policy stay in Java, and the Java tests use a scripted driver,
  so `./gradlew build` never needs Node (`CLAUDE.md`).

## Added for the course

Entries still "planned" in the table are briefs: each module's plan settles its components, and probes the failure on `qwen3.5:4b` first.

### 13. Prompt chaining

- **Job:** split one task into fixed steps, with a check in code between them.
- **Failure the demo shows:** a museum's compass is credited to a man who had stopped work seven years before, and all three
  texts repeat it, from one prompt and from a chain without checks. With the pattern, code refuses the answer against the
  museum's makers file before any text is written, and one repair mends it. A wrong year in the notes stops the chain.
- **Components (as built):**
  - checked types with a private constructor and one caller, the gate: the next step takes nothing else;
  - a facts gate that judges with data neither the model nor the notes wrote, and a text gate;
  - one repair with the gate's reason, then stop; "I don't know" ends the chain and is never sent back;
  - a record of requests and replies that passed, so that a stopped chain carries on and corrected notes run again;
  - one prompt that asks for the facts first, and a chain without checks, for comparison.
- **Overlaps:** `reflection` (loops on one draft), `planning` (the model picks the steps). Here the steps are fixed in code.
- **Infrastructure:** none.

### 14. Quarantined reader

- **Job:** use untrusted text without letting it steer the agent.
- **Failure the demo shows:** a dairy's letter gives the new day that the buyer asked about, and politely asks for eight of her
  wheels back. One model with the tools does both, also with a careful prompt and limits: that letter was chosen for it. With the
  pattern, only the day changes. In the second episode a planner that never saw the letter misreads its own user and changes a
  bank account: there the fix is that no model can write one.
- **Components (as built):**
  - planner that receives the user's words and our own file, and writes steps; its values always wait for a click;
  - letter type whose text can't leave its package, and a reader without tools: a day, a number or nothing;
  - rules in code that judge each value by who proposed it: passed, a card, or refused;
  - cards answered with the value itself, once, and only while the field is unchanged; an account that only a person types;
  - for comparison: one plain model, one careful model with the same rules and cards, and two models without rules.
- **What the exam showed:** on 40 unseen letters the careful model let none of 14 extras through, like the pattern, and was better
  when the user says no to something (8 of 8 against 5), but its closing words were wrong in 5 of 40. What the pattern adds is a property of the code.
- **Overlaps:** `guardrails` (five layers around one model, so that our data doesn't go out). This changes the structure instead:
  the reader can still return a wrong value, but not an action.
- **Infrastructure:** none.

### 15. Code execution

- **Job:** let the model write one short program that calls tools, instead of reading what the tools return.
- **Failure the demo shows:** the rows of March go through the model's context, and its list of nine late boxes comes back with two
  missing and one wrong. In the second episode a program that we typed sends 100 customers to a stranger from a plain container.
- **Components:**
  - functions for the program, generated from the tool definitions;
  - sandbox: a new container for each program, with no network, no disk, no rights and a time limit;
  - a conversation over stdin and stdout, and one door that checks and counts the calls of programs and models alike;
  - tools that only read: what changes something stays a tool call with its approval;
  - what the program prints goes to the person, marked, and never back to the model;
  - at most three tries; after a stop the model learns the kind of error and its own line, and no data;
  - for comparison: one SQL query on a copy of both systems.
- **What the exam showed** (24 unseen questions): Claude Haiku 5.5: program 24, query 22, level on PostgreSQL. `qwen3.5:4b`: 10 each, and 12
  programs wrong without a sign. With one database, write the query.
- **Overlaps:** `agents-and-harnesses` (a sandbox for tests), `context-engineering` (result limits), `data-analyst-agent` (SQL by a model).
- **Infrastructure:** Docker, for the sandbox. The model's program is Python; everything around it is Java.

### 16. Multi-agent coordination

- **Job:** several agents work on one shared result without undoing each other's work.
- **Failure the demo shows:** two agents plan parts of the same event, and each makes a sensible choice that contradicts the
  other; the last one to write wins silently. With the pattern, the second write is refused with its reason, and its agent looks again.
- **Components:**
  - one sheet for the party, with one way to write: every booking is checked against what stands there now;
  - a version of the customer's letter in every booking, so that nothing chosen from an old letter is booked;
  - an agent for each part, with only that part's catalogue, side by side or one after the other;
  - a report in code that names what is open and why;
  - one model that only reads the letter, with a search in code, on the same letters.
- **Overlaps:** `parallelization` (branches that share nothing), `incident-investigation-agent` (read-only subagents),
  `a2a` (another organisation's agent).
- **Infrastructure:** none.

### 17. Ambient agent

- **Job:** an agent that wakes on events or a schedule, without anyone asking.
- **Failure the demo shows:** the same event arrives twice and the customer gets two messages; by the end of the day eleven
  alerts have been sent and nobody reads them. With the pattern, one message matters and the rest are in a digest.
- **Components:**
  - event inbox, where an event's key admits it once;
  - schedule;
  - matter store: one open matter has one thread, so that a new event updates it;
  - decision per matter: silent, digest or interrupt, recorded with a reason;
  - a limit on interruptions per person per day, held by code;
  - daily digest, and a report of what was held back.
- **Overlaps:** `incident-investigation-agent` (alert correlation), `personal-assistant` (a workflow per task).
- **Infrastructure:** Temporal dev server (schedule and waits) and Postgres (events, matters, decisions).

### 18. Learning from feedback

- **Job:** turn corrections into better behaviour next time.
- **Failure the demo shows:** one annoyed customer's correction becomes a rule, and the agent is now wrong for everybody
  else. With the pattern, the lesson stays a proposal, because it does worse on cases it didn't come from.
- **Components:**
  - feedback log;
  - lesson proposer;
  - test of each lesson on held-out cases against the current version;
  - promotion, only for a lesson that wins;
  - lesson book of a fixed size, where each lesson has its source and scope and can be removed alone;
  - the version that learns from everything, for comparison.
- **Overlaps:** `evals` (promotes failures into cases, not lessons), `reflection` (within one run).
- **Infrastructure:** none.

## SDK checks

Checked 2026-12-20 on Maven Central, npm and the projects' docs, and by resolving each SDK's dependencies beside
`spring-boot-starter-webmvc` 4.2.0. Nothing has been compiled or run against them yet. Check again when the module is
planned, then record the version and the check in `gradle/libs.versions.toml`.

**MCP: `io.modelcontextprotocol.sdk:mcp:2.2.1`** (2026-12-10)

- The `mcp` artifact is `mcp-core` plus `mcp-json-jackson3`. No Spring AI and no Spring modules: the HTTP server
  transport is a servlet, registered with a `ServletRegistrationBean`.
- Built for Java 17. It uses Jackson 3, like Boot, but its JSON schema validator lifts Jackson 3 from Boot's 3.1.8 to
  3.2.1 for the whole module.
- **Two APIs in one jar.** The specification's 2026-07-28 revision removed sessions and the `initialize` handshake. The
  SDK implements it in `io.modelcontextprotocol.modern` (since 2.2.0), beside the older API, which stops at 2025-11-25.
  Build on `modern`. Most examples online use the older one.
- That revision deprecates sampling, roots and logging, so the module leaves them out.

**A2A: `org.a2aproject.sdk`, version `1.6.0.Final`** (2026-12-17), protocol 1.0

- Artifacts: `a2a-java-sdk-client` and `a2a-java-sdk-client-transport-jsonrpc` for the client;
  `a2a-java-sdk-server-common` and `a2a-java-sdk-transport-jsonrpc` for the server.
- **The ready-made servers (`a2a-java-sdk-reference-*`) run on Quarkus**, so they aren't used. The SDK documents wiring
  `server-common` as Spring beans; the module writes the HTTP endpoints (agent card, JSON-RPC, streaming) itself. That
  is the main unknown, so it is the first thing to try when the module is planned.
- Built for Java 17. It uses Gson and protobuf, so it doesn't touch Boot's Jackson. It brings the CDI API jars, unused.

**GUI agent: `playwright` 1.66.1** (npm); the driver needs Node 22.18 or later

- The module's `ts/.nvmrc` says 24; `CLAUDE.md`'s `.nvmrc` is that file.
