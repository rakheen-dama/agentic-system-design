# Module briefs

Input for the planners, not plans: components are a starting point, and anything the demo doesn't need should go. The
process, order and ports are in [`HANDOVER.md`](HANDOVER.md).

None of these has a lesson behind it, so each plan rests on primary sources **that the planner opened**. The titles and links
below were checked on 2026-12-25, but the papers were not read. Statements here about how a library or a model behaves are
expectations until a planner has checked them. "Probe" is what to try on `qwen3.5:4b` before the plan is reviewed.

---

## 1. Prompt chaining (pattern, Java)

- **Job:** split one task into fixed steps, with a check in code between them.
- **Failure on screen:** step one misreads a fact, and every later step builds on it politely and confidently. With the
  pattern, the check stops the chain at step one and says which fact failed.
- **Guarantee:** a step runs only on an output that passed its check, because the next step accepts only the checked type.
- **Components:** typed steps; a gate per step; one repair with the gate's message, then stop; a record of each step's input
  and output, so a run can restart at the failed step; one big prompt as the comparison.
- **Example idea:** a museum turns curators' notes into a wall label, an audio-guide text and a children's version. Dates and
  names must match the notes.
- **Episodes:** (1) one prompt or a chain, and what a gate buys.
- **Overlaps:** `reflection` (loops on one draft), `planning` (the model picks the steps). Here the steps are fixed in code.
- **Probe:** does the one-prompt version, or an ungated chain, really get a fact wrong often enough to show?
- **Source:** [Building effective agents](https://www.anthropic.com/engineering/building-effective-agents).

## 2. Data analyst agent (breakdown, Java + Postgres)

**Job.** Someone in the business asks a question in plain words and gets a number they can act on, with what it means.

**Failure on screen.** "How much did we take last weekend?" The SQL runs, the number looks fine, and it is wrong. Nothing
errors, which is what makes this problem different from every other module here.

**Example idea.** Saltmarsh Cinemas, eight small cinemas. The data holds honest traps, each of which gives a believable
wrong number:

| Trap | Wrong number it gives |
|---|---|
| An order has many tickets and many snacks | Joining both counts each ticket once per snack: takings inflated |
| Refunds sit in their own table | Gross reported as net |
| Late shows end after midnight | Saturday's takings land on Sunday |
| "Takings", "box office" and "revenue" differ | Two managers, two numbers, one word |
| A cinema closed for repairs in March | A fall in sales that isn't one |

**Guarantees, and what makes each hold**

| Guarantee | Mechanism to plan for |
|---|---|
| A figure marked "official" follows the agreed definition | Only code can produce one: the model picks a metric, grouping and period by name, and a compiler writes the SQL from a versioned definition |
| Nobody sees another region's figures | A separate Postgres login per access level, with row-level security tied to that login |
| A question can't change data or tie up the database | A role with no write rights, one statement per call, a cost check with `EXPLAIN` first, and a time limit enforced from outside |
| Every number in the answer came from a result | Results are saved; the model writes placeholders that point at cells, and code fills in the numbers |
| A figure outside the agreed definitions says so | Free SQL is a separate path with a separate label. It can't write the official one |

**Watch out: model-written SQL runs inside the session.** It can call `RESET ROLE`, `SET statement_timeout` or `set_config`.
So access can't depend on `SET ROLE` or a session variable, and the time limit can't be only a session setting. The plan
must show that each mechanism survives SQL that tries to undo it. This is a good hardening test, and an episode.

**Components, in request order**
1. Gateway and run (copied skeleton).
2. Who is asking: user to database login. The model never sees or names it.
3. Metric catalogue: name, plain-words definition, SQL, allowed groupings, owner, version.
4. Question reader: metric, grouping, filters and period as a typed request. Code resolves "last weekend" to dates. If two
   metrics fit, it asks.
5. Metric compiler: typed request to SQL.
6. Free SQL path for what the catalogue doesn't cover: relevant tables only, checks before running (one read-only
   statement, cost, a join that multiplies rows, found from foreign keys), then a limited number of repairs.
7. Runner: read-only transaction, row cap, outside time limit; saves the result with its SQL.
8. Answer writer: words from the model, numbers from the saved result, plus definition, period and how fresh the data is.
9. Question set with known answers: right, wrong, asked or declined, reported apart. **Wrong but confident is the headline.**

**Episodes**
1. The confident wrong number (the double-counted join).
2. Agree on what "takings" means: the metric catalogue and its compiler.
3. "Which revenue?": asking instead of guessing, and dates resolved by code.
4. The question it wasn't built for: free SQL, checked and labelled.
5. Who may see what, when the model writes the SQL.
6. Is it any good? Measuring wrong answers apart from declined ones.

**Models.** 4B by default. Opt-in Haiku on the free SQL path, to show what a stronger model fixes and what it doesn't.

**Probe.** (a) Does the 4B's free SQL double-count, and how often? (b) Does it pick the right metric from about ten? (c) Does
it use placeholders, or write digits? If (c) fails, let code write the figures line and the model only the sentence around it.

**Leave out:** charts (a possible later episode using code execution), dashboards, saved reports, a visual editor.

**Overlaps:** `support-agent` (a code-owned decision), `rag` (permissions inside the query), `personal-assistant` (a login
per user), `evals` (measuring).

**Sources:** [BIRD](https://arxiv.org/abs/2305.03111), [Spider 2.0](https://arxiv.org/abs/2411.07763),
[row-level security in Postgres](https://www.postgresql.org/docs/18/ddl-rowsecurity.html).

## S. Voice spike (throwaway, Python + Java, no PR)

- **Question to answer:** can a booking call on this Mac feel like a conversation? Half a page, then the user decides.
- **Measure:** time from the caller's last word to the first sound back, p50 and p95 over at least 20 turns, on the 4B with a
  short prompt and on Haiku; whether an interruption stops the speech; and whether the record can hold what the caller
  **heard**, not what was generated.
- **Known risk:** `support-agent`'s first token took about 10 s (cheap route) and 41 s (strong) at p50. Its prompts were long.
- **Limits:** speech models must fit beside Ollama's one resident model. At most $1. Results go in
  `tasks/course-modules/voice-spike.md`, committed with module 3's pull request; the code isn't merged.

## 3. Memory (core concept, Java + Postgres)

- **Job:** remember across sessions what helps, and stop using what is no longer true.
- **Failure on screen:** the assistant acts on a fact that stopped being true months ago, and can't say where it got it.
- **Guarantees:** every memory points at the message it came from (foreign key); a correction closes the old fact rather than
  sitting beside it; a forgotten fact can't return from a summary or an index; memories are written by one writer; what is
  loaded into every session has a fixed size.
- **Components:** transcript log; fact extractor; facts with source and valid-from/valid-to; conflict rule; retrieval; small
  always-loaded profile; offline tidy-up pass that may only propose; forget; evaluation across sessions.
- **Example idea:** a hearing-aid clinic's or a piano tuner's assistant, where a customer's details change over a year.
- **Episodes:** (1) it remembered the wrong thing; (2) facts with dates and sources; (3) what to load and what to look up;
  (4) tidying up without inventing; (5) forgetting for real; (6) does memory help? With and without, measured.
- **Overlaps:** `personal-assistant` (profile, notes, tombstones) and `context-engineering` (case notes). New here: time,
  corrections, provenance and the tidy-up pass, each in depth.
- **Probe:** does the 4B recognise that a new statement replaces an old one? If not, ask it a yes/no question per candidate.
- **Sources:** [The components of agent memory](https://www.anthropic.com/engineering/components-of-agent-memory) (read: four
  layers, an offline "dreaming" pass, a wrong note trusted in later sessions),
  [LongMemEval](https://arxiv.org/abs/2410.10813), [Zep](https://arxiv.org/abs/2501.13956),
  [MemGPT](https://arxiv.org/abs/2310.08560).

## 4. Quarantined reader (pattern, Java)

- **Job:** use untrusted text without letting it steer the agent.
- **Failure on screen:** a supplier's email contains an instruction, and the agent follows it. With the pattern, the same email
  changes at most one value, which code then checks.
- **Guarantee:** the model that plans and calls tools never receives untrusted text; the model that reads it has no tools and can
  return only typed values. Values carry where they came from, and a rule in code decides which may reach which tool.
- **Components:** planner on the user's request only; reader with a schema; value store with labels, where the planner sees
  names and not contents; flow rules at the tool; the one-model version for comparison.
- **Be honest about:** the reader can still return a wrong value. The pattern limits what a lie can do, not whether it is told.
- **Episodes:** (1) why a better prompt doesn't fix it; (2) two models and a rule in code.
- **Overlaps:** `guardrails` (five layers around one model). This changes the structure, so say what each one stops.
- **Probe:** does the one-model version follow the instruction often enough to show? `guardrails` measured 6 of 10.
- **Sources:** [Defeating Prompt Injections by Design](https://arxiv.org/abs/2503.18813),
  [Design Patterns for Securing LLM Agents](https://arxiv.org/abs/2506.08837).

## 5. Code execution (pattern, Java + Python in the sandbox)

- **Job:** let the model write one short program that calls tools, instead of one tool call per turn.
- **Failure on screen:** finding three late deliveries among 400 records fills the context, costs a lot and still misses one.
  With the pattern, the program filters the records and only three come back.
- **Guarantees:** the program reaches tools only through a bridge that applies the same tool policy as a normal call; it has no
  network, a time limit and a throwaway container; large data never enters the model's context unless the program prints it,
  and printing is capped.
- **Components:** tool stubs generated from the definitions; Docker sandbox; bridge over stdin/stdout or a socket; policy and
  call budget at the bridge; result cap; error returned for a limited number of repairs; tokens compared both ways.
- **Episodes:** (1) 400 records, two ways; (2) the program is untrusted code.
- **Overlaps:** `agents-and-harnesses` (sandbox for tests), `context-engineering` (result limits).
- **Probe:** can the 4B write a correct 10-20 line Python program against two stubs? If it can't, keep Haiku for the live demo and
  say so; the guarantees don't depend on the model.
- **Sources:** [Code execution with MCP](https://www.anthropic.com/engineering/code-execution-with-mcp) (its example: 150,000
  tokens to 2,000), [Executable Code Actions](https://arxiv.org/abs/2402.01030).

## 6. Multi-agent coordination (pattern, Java)

- **Job:** several agents work on one shared result without undoing each other's work.
- **Failure on screen:** two agents plan parts of the same event and each makes a sensible choice that contradicts the other; the
  last one to write wins silently.
- **Guarantees:** each part has one owner; a write names the version it was based on and is refused if that has moved; a shared
  decision is recorded once and every agent reads it before starting; the merge is code and names conflicts.
- **Components:** coordinator with typed assignments; a board of decisions with owners and versions; workers with their own
  contexts; compare-and-set writes; merge with a conflict list; a single agent on the same task for comparison.
- **Be honest about:** when one agent does it as well for less. Report tokens and quality for both.
- **Episodes:** (1) two agents, one plan, no agreement; (2) do you need more than one agent?
- **Overlaps:** `parallelization` (branches that share nothing), `incident-investigation-agent` (read-only subagents).
- **Sources:** [Why Do Multi-Agent LLM Systems Fail?](https://arxiv.org/abs/2503.13657),
  [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system).

## 7. Deep research agent (breakdown, Java + Postgres + Temporal)

- **Job:** answer an open question from many sources of uneven quality, in a report whose claims can be checked.
- **Failure on screen:** a confident finding with five citations, and all five copy the same press release.
- **Guarantees:** every claim points at saved passages (foreign key); support is counted in **independent** sources, with copies
  grouped by code; contradicting evidence is shown; the run ends by a rule (budget, or no new claims in a round), never
  because the model feels done; page text never reaches the model that plans.
- **Components:** scope and plan; frozen web (written by us, 60-100 pages with copies, errors, an outdated page and an
  injected one) behind a search and fetch interface; workers with their own contexts; source store with copy grouping;
  claim ledger; gap finder and stop rule; report writer that can cite only ledger ids; checker in a clean context; evaluation
  against the facts planted in the frozen web.
- **Example idea:** a small town deciding whether to replace its street lights, with invented studies and local news.
- **Episodes:** (1) five citations, one source; (2) plan and split; (3) the claim ledger; (4) when sources disagree; (5) when to
  stop; (6) a page that gives orders; (7) grading a report.
- **Overlaps:** `incident-investigation-agent` is close (evidence, subagents, verifier): keep those parts small. New here:
  source independence, contradictions, the stop rule and a long report. The plan must show that most of the code is new.
- **Probe:** can the 4B pull claims with exact quotes from a page? The lead probably needs Haiku.
- **Sources:** the research-system post above, [STORM](https://arxiv.org/abs/2402.14207).

## 8. Invoice processing agent (breakdown, Java + Python + Postgres + Temporal)

- **Job:** turn scanned invoices into approved payments, and send a person only the ones that need one.
- **Failure on screen:** a smudged 1 is read as a 7, the total is plausible, and it gets paid.
- **Guarantees:** a document is processed once (its hash is the key) and an invoice is paid once (supplier and number);
  nothing is paid unless the lines add up and it matches an order; each field keeps where on the page it came from; how much
  is automated is a setting chosen from measured errors.
- **Components:** intake; **Python reader** (rendering, layout, text; HTTP on loopback); model extraction into typed fields;
  checks in code (sums, tax, order match, duplicates, changed bank details); exception queue with the page region shown;
  approval; payment through a fake bank with faults; a labelled set with accuracy per field and automation against errors.
- **Example idea:** a village brewery co-operative's suppliers. All documents are generated by a script in the module, with
  noise added.
- **Episodes:** (1) the plausible wrong total; (2) reading a page; (3) checks that need no model; (4) the exception queue;
  (5) paid once; (6) how much can you automate at one error in a thousand?
- **Overlaps:** `resource-aware-optimization` (totals as a check), `support-agent` (exactly-once payment). New here: vision,
  volume, exceptions and choosing the threshold.
- **Probe:** the 4B's vision on 20 generated scans, field by field, against plain text extraction. This decides the design.
- **Sources:** the planner finds them; start with the docs of the document library chosen, and check its licence.

## 9. Ambient agent (pattern, Java + Postgres + Temporal)

- **Job:** an agent that wakes on events or a schedule, without anyone asking.
- **Failure on screen:** the same event arrives twice and the customer gets two messages; by the end of the day, eleven alerts
  have been sent and nobody reads them.
- **Guarantees:** one event is handled once; one open matter has one thread, so a new event updates it; staying silent is a
  recorded decision with a reason; a limit on interruptions per person per day is held by code.
- **Components:** event inbox with keys; schedule; matter store; decision (silent, digest, interrupt); interruption budget;
  daily digest; report of what was held back.
- **Example idea:** a community greenhouse watching temperature, watering and deliveries.
- **Episodes:** (1) eleven alerts and the one that mattered.
- **Overlaps:** `incident-investigation-agent` (alert correlation), `personal-assistant` (task workflows).
- **Probe:** can the 4B judge "interrupt or not" from facts? If not, code decides and the model only writes the message.

## 10. Model serving (core concept, Java + Redis + Postgres)

- **Job:** one gateway that many applications share, with fairness, limits, fallback and caching.
- **Failure on screen:** one team's overnight batch makes the customer chat time out. Then a cache returns one customer's answer
  to another, because the questions looked alike.
- **Guarantees:** a tenant can't use more than its share while others wait; tokens are reserved before a call and settled
  after; a cached answer can't cross tenants or versions, because both are in the key; a fallback is named in the response.
- **Components:** tenant identity; token-based limits; fair queue with interactive ahead of batch; provider chain with a circuit
  breaker; exact and similarity caches; batch lane; usage ledger; load test.
- **Episodes:** (1) requests are the wrong unit; (2) the noisy neighbour; (3) when the provider is down; (4) the cache that
  answers the wrong question; (5) batch work at the back of the queue.
- **Overlaps:** `llm-fundamentals` (one app's gateway); the sibling repo's `api-gateway`, `redis` and `caching`.
- **Note:** most of this runs against a simulated provider with set latencies and limits. Say so; use Ollama for one live run.

## 11. Operating agents (core concept, Java + Postgres + Temporal)

- **Job:** change an agent that is already running, see what it does, and get back when a change is bad.
- **Failure on screen:** a new prompt ships; nothing errors, but refunds double by the afternoon. Then a deploy breaks the runs
  that were waiting for approval.
- **Guarantees:** a run keeps the version it started with (prompt, tools and model as one release); every action can be traced to
  a release; a release that breaks its limit is stopped by code; waiting runs survive a deploy; one switch stops all writes.
- **Components:** release bundle and registry; traces in OpenTelemetry's GenAI conventions; behaviour measures (tool rates, cost,
  handovers), not only errors; gradual rollout with automatic stop; rollback; workflow versioning; kill switch at the tool gate.
- **Episodes:** (1) nothing errored; (2) a trace you can read; (3) what is a release?; (4) roll out to a few, stop by itself;
  (5) deploying under runs that wait; (6) the switch.
- **Overlaps:** `evals` (before release, A/B, shadow). This starts where the gate ends. `agents-and-harnesses` lists missing
  workflow versioning as a known limit.
- **Sources:** [OpenTelemetry GenAI conventions](https://github.com/open-telemetry/semantic-conventions-genai) (check their stability
  status), [Temporal worker versioning](https://docs.temporal.io/worker-versioning).

## 12. Learning from feedback (pattern, Java)

- **Job:** turn corrections into better behaviour next time.
- **Failure on screen:** one annoyed customer's correction becomes a rule, and the agent is now wrong for everybody else.
- **Guarantees:** a lesson is a proposal until it beats the current version on cases it didn't come from; each lesson points at the
  feedback behind it and can be removed alone; the lesson list has a fixed size.
- **Components:** feedback log; lesson proposer; test on held-out cases; promotion; lesson book with source and scope; removal;
  the version that learns from everything, for comparison.
- **Episodes:** (1) the lesson that made it worse.
- **Overlaps:** `evals` (promotes failures into cases, not lessons), `reflection` (within one run).
- **Sources:** [Agentic Context Engineering](https://arxiv.org/abs/2510.04618), [Reflexion](https://arxiv.org/abs/2303.11366).

## 13. Model adaptation (core concept, Python + a Java gate)

- **Job:** fine-tune a small model for one narrow task, and know whether it was worth it.
- **Failure on screen:** the tuned model scores higher on its task, and has become worse at something nobody measured.
- **Guarantees:** training data and test cases can't overlap (checked by content, with near copies); nothing ships unless it beats
  the prompt-only version on held-out cases and stays level on a set of other tasks; a model is traceable to its data, base
  and settings.
- **Components:** dataset built from labelled examples; split and leak check; LoRA training with `mlx-lm`; the same questions to
  the base model, a better prompt and the tuned model; gate; model registry; rollback.
- **Feasibility first, before the plan:** which base weights `mlx-lm` can train on 32 GB, and how the result is served (its own
  server, or imported into Ollama). Nothing here has been tried. Stop Ollama's model while training. If a 4B doesn't fit,
  use a smaller one and say so. Pin weights by revision.
- **Episodes:** (1) try the prompt first; (2) the data is the work; (3) training on a laptop; (4) better at one thing, worse
  at others; (5) was it worth it?
- **Overlaps:** `evals` (gate, intervals), `routing` (a good narrow task).
- **Sources:** [LoRA](https://arxiv.org/abs/2106.09685), [mlx-lm](https://github.com/ml-explore/mlx-lm).

## 14. Agent platform (breakdown, Java + one Python agent + Postgres + Temporal)

- **Job:** other teams bring agents; the platform runs them safely, fairly and visibly.
- **Failure on screen:** one team's looping agent uses up everybody's budget, and another's reads a secret that wasn't its own.
- **Guarantees:** a run survives the loss of its harness and its sandbox, because the session log lives outside both; credentials
  never enter a sandbox; a tenant's quota is reserved before work starts; tools are granted per agent version and denied by
  default; the platform treats an agent in any language alike.
- **Components:** agent registry with versions; session log; stateless harness that can resume from it; sandbox pool; tool gateway
  with a credential vault; quotas and fair scheduling; run API with streaming; usage per tenant; one Java and one Python agent.
- **Episodes:** (1) three teams, three home-made loops; (2) the session is the truth; (3) hands without keys; (4) fair shares;
  (5) kill it mid-run; (6) bring an agent in another language.
- **Overlaps:** nearly every module. Keep each borrowed part small and link to its module; the lesson is the **boundaries**
  between session, harness, sandbox and tools. Plan the cuts first, since this is the likeliest to grow too big.
- **Sources:** [Scaling Managed Agents](https://www.anthropic.com/engineering/managed-agents) (session, harness and sandboxes
  as separate parts, credentials kept out of the sandbox).
