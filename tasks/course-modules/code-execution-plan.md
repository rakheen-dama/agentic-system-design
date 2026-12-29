# Plan: `agentic-patterns/code-execution`

Module 5 of the course ([brief](MODULES.md#5-code-execution-pattern-java--python-in-the-sandbox), [process](HANDOVER.md), [words and tables](COURSE.md)).
Second version, 2026-12-29, before any code, after two reviews of the first. **Open: the reader's grades and Haiku's half of the probe; what waits for them is in *[ ]*.** Path `:agentic-patterns:code-execution`, package
`com.agenticsystemdesign.codeexecution`, app on 127.0.0.1:8124. No compose project. Java, and Python in a container.
The probe's scripts, questions, keys and marks are in [`code-execution-probe/`](code-execution-probe).

## 1. Summary

Pennybrook Veg Boxes (invented) brings 100 customers a box a week. Two systems know about it, each with its own API: the van company's app has the 400 deliveries of March, the customers' book has names, villages, sizes and notes.

**The first 200 words of the README** (numbers in *[ ]* wait for Haiku and the blind reader):

> # Code execution: send the question to the data
>
> Ines runs the office of a veg box round. The van company's app has the deliveries, her customers' book the names. She asks her assistant for *all boxes in March that were more than 90 minutes late*. It
> loads 400 deliveries into its context, works for 51 seconds, and answers: **"None ... The maximum delay recorded was 95 minutes."** There are three.
>
> With this pattern the model never sees a row. It writes a few lines of Python that call the same app and print the three: 1,250 tokens instead of 15,300, 9 seconds.
>
> **It doesn't cure wrong answers.** On 16 test questions the small model's programs were right on *[9, two by luck]* and wrong without a sign on *[7]*; Claude Haiku 5.5's on *[ ]* and *[ ]*. **A plain SQL
> query over a copy of both systems did as well or better:** *[6 and 7, and 35 against 29 of 45 others; Haiku ]*. If your rows are in one database, start there. A program needs no copy, only the tools that exist.
>
> And a program that a model wrote is untrusted code. In a plain `docker run python`, one sent all 100 customers' names and notes to a stranger. In our sandbox, nothing.

**What the module teaches,** in one sentence each:

1. Send the question to the data, not the data to the model: by a query where one database has all rows, by a program where only tools reach them.
2. A program that a model wrote is untrusted code, and `docker run python` is not a sandbox.
3. A program or a query that runs and prints a wrong answer looks as good as a right one. The sandbox doesn't help there.

**A program may only read.** Whatever changes something stays an ordinary tool call with its approval, which
[`human-in-the-loop`](../../agentic-patterns/human-in-the-loop) teaches. In the first probe programs were the weaker way to give credits on both
models (1 of 5 right against 3 of 5 on the 4B, 3 against 4 on Haiku), and a loop repeats an effect.

## 2. Sources, all opened on 2026-12-29

| Source | What we take from it |
|---|---|
| Anthropic, [Code execution with MCP](https://www.anthropic.com/engineering/code-execution-with-mcp) | Tools as functions that a program calls; only what it prints comes back (their example: 150,000 tokens to 2,000). "Running agent-generated code requires a secure execution environment" |
| Claude docs, [Programmatic tool calling](https://platform.claude.com/docs/en/agents-and-tools/tool-use/programmatic-tool-calling) | The managed form of this pattern, and when it doesn't pay: on τ²-bench, one or two calls a turn, the same scores at about 8 % more cost. "Do not rely on `allowed_callers` as a security boundary" |
| Wang et al., [Executable Code Actions Elicit Better LLM Agents](https://arxiv.org/abs/2402.01030) (v4, ICML 2024) | Python as the form of an action; up to 20 % higher success. **Not for every small model:** in table 3, Mistral-7B solved 0.0 % with code and 3.7 % with JSON |
| Docker: [`run`](https://docs.docker.com/reference/cli/docker/container/run/), [resource limits](https://docs.docker.com/engine/containers/resource_constraints/), [logging](https://docs.docker.com/engine/logging/configure/), [proxies](https://docs.docker.com/engine/cli/proxy/) | The flags. The default `json-file` log keeps everything a container prints, without a limit; the CLI copies the proxy settings of `~/.docker/config.json` into every container |

## 3. What is new here

[`agents-and-harnesses`](../../core-concepts/agents-and-harnesses) runs code that was written to be tested, and reads its exit code; its container
talks to nobody. Here the program **talks to our tools while it runs**: the bridge, its protocol and its policy are new, and most of the code.
[`context-engineering`](../../core-concepts/context-engineering) cuts a large result; here it never comes near the model.
[`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent) is about SQL that a model writes; here a small query tool is the rival.
[`quarantined-reader`](../../agentic-patterns/quarantined-reader) keeps a letter from the model with the tools; here all data is kept from the model.
[`gui-agent`](../../agentic-patterns/gui-agent) is the example for a second language behind stdin and stdout.

## 4. Component map

```mermaid
flowchart TD
  Q[Ines's question] --> A[2 Analyst<br/>model: functions as text, no data]
  T[(1 ShopTools<br/>the van's app, the customers' book)] -->|as Python functions| A
  A -->|"Can't tell: ..."| P
  A -->|a program| S
  subgraph S[3 DockerSandbox: a new container, no network, no disk, no credentials]
    R[runner.py] --- G[the program]
  end
  S <-->|4 Conversation<br/>one JSON line per call| D{5 Door<br/>known tool? good arguments?}
  D --> T
  S -->|stopped: kind of error and line, our words| A
  S -->|ended: what it printed| P[6 Report<br/>printed by the program, marked;<br/>counted by us]
  P --> I[Ines]
  A -.->|the rival: one SELECT| H[(7 QueryTool<br/>a copy of both in H2)]
  L[8 ToolLoop: without the fix] -.->|tool calls, rows into the context| D
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Test |
|---|---|---|---|---|---|
| 1 | `ShopTools`, `Functions` | One definition gives the text that the model reads, the Python function and the check of the arguments. Every tool reads; none changes anything | Generated from the MCP servers' schemas | Two tools over two CSV files | C3, H1 |
| 2 | `Analyst` | At most three programs a question. Between two of them the model learns why the last one stopped, in our words, and nothing that it printed or read | Same | Same | C2, C5 |
| 3 | `DockerSandbox` | No network, nowhere to write, nothing secret to find; 10 seconds from `ready`; removed however it ended, or said aloud | A microVM (Firecracker) or gVisor per program | A hardened container: **shares the kernel** | K1-K6 |
| 4 | `Conversation` | Whatever arrives is a call, an end, or the end of the run. Java cuts and counts | Same, over vsock | stdin and stdout of `docker start` | C5, H2 |
| 5 | `Door` | A program gets what a tool call gets, no more. What was read, asked and refused is counted here | A tool gateway with the asker's identity | One asker, no login | C3, C6 |
| 6 | `Report`, `Outside` | Text that isn't ours is marked on every line and can't move the cursor; every number comes from the door | Same | Plain text | C6, H3 |
| 7 | `QueryTool` | One SELECT, by a login that may only read, 3 seconds, 40 rows shown and all counted | A read replica; [`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent) | H2 in memory, filled at the start | C4, H4 |

8 is `ToolLoop`, without the fix: the same two tools, results into the context, through the same `Door`. `PlainContainer` is episode 2 without the fix.

## 5. Structure check

```java
/** Asks for a program (or a query), runs it, and sends it back when it stopped: at most three tries. */
Answer answer(Run run, String question, Language language) {
    var tries = new ArrayList<Attempt>();
    while (tries.size() < 3 && !sameTwice(tries)) {
        Reply reply = write(run, question, language, tries);   // sees the question, the functions, and why the last one stopped
        if (reply.cantTell()) return Answer.cantTell(reply.text(), tries);
        Attempt attempt = reply.code().map(language::run).orElse(Attempt.NOTHING_WRITTEN);
        tries.add(attempt);
        if (attempt.ending() == Ending.NO_SANDBOX) return Answer.noSandbox(attempt);
        if (attempt.finished()) return Answer.printed(attempt, tries);
    }
    return Answer.none(tries);
}
```

`Language` has two implementations, `Programs` (Python in the sandbox) and `Queries` (the rival): prompt, how to run, and the word
"program" or "query". So both get the same loop, the same repairs and the same way to say that they can't tell. `sameTwice`: when the second copy
of the same text has run and stopped, a third won't help.

**"Can't tell".** The first line of a program names the field for each thing that the question asks about. If there is none, the reply is a line
`Can't tell: ...` and no program. `Reply` looks for that line, and for `= no field` in the first one, before it looks for a program: a reply that holds both isn't run. And the
door refuses days for which the van's app has nothing, since an empty list reads like a quiet month.

**The protocol,** one JSON object per line, over stdin and stdout. (A Unix socket works too, but needs a mount and a clean-up, and stays when the app dies.) From the container: `{"ready": true}`; `{"call": "list_deliveries", "arguments": {...}}`; at the end
one message, `{"printed": "...", "error": null, "line": null}` or `"error": "KeyError", "line": 6`. To it: the program with its functions,
then for each call `{"result": ...}` or `{"refused": "..."}`.

- **The program can write to the protocol itself,** since it shares a process with `runner.py`. So nothing in it is trusted. A faked call goes
  through the door. A faked end is an end. A faked result fools only the program. **It can't speak to our side in another voice.**
- `print` goes into the last message, never to the pipe: `runner.py` moves the protocol to other file numbers and points 0, 1 and 2 at `/dev/null`.
- **What the runner does for an honest program:** one lock around a call and its answer; threads are waited for, and an error in one is the
  program's; `sys.exit("...")` with anything but 0 is an error; `NaN` can't be sent.

**What the model learns from a stop:** `KeyError: there is no such key (line 6 of the program: weeks[d["week"]] += 1)`. The kind counts only if it is on
Java's list, with our words behind it; else it is "an error of its own". The line is a number, and Java looks it up in the text that the
model wrote. For a refusal: the door's own sentence, which never repeats an argument. The exception's message stays in the container: 436
characters of it carried 393 of the 400 deliveries. A kind and a line number are what is left to a program that wants to be heard.

**Endings.** `FINISHED`; `FAILED` (kind, line); `STOPPED`, with our reason: 10 seconds, 500 calls, a message over 64 KB ("it printed too much"), not the
protocol, ended without a last message (memory, or `os._exit`), printed nothing; `NOTHING_WRITTEN`: no block, or a reply cut at 900 tokens; `NO_SANDBOX`.
All but the first and the last go back to the model. **After `NO_SANDBOX` nobody is asked again:** no program ran, the answer is "start Docker", and nothing runs outside
a container instead.

**Orders to Docker,** each with a limit of 20 seconds, its answer read: `docker create`, `docker start --attach --interactive`, `docker rm --force`.

- `create` has answered before `start` is sent, so a removal can't overtake a creation (40 moments tried: nothing left behind; with `docker run`, 31 of 39).
- Everything before `ready` is `NO_SANDBOX`. The program's 10 seconds begin at `ready`. (Tried with each order held for 7 seconds.)
- No `--rm`: with it, Docker's own removal and ours met, and ours answered "already in progress". There is one remover.
- After `rm`, the CLI is destroyed, which closes both pipes and ends a talk that is stuck in a read or a write.
- An `rm` that fails is in the report and the log: `the container asd-code-execution-... may still be there`.
- If Docker hangs inside `create`, only the sweep at the next start helps. The sweep removes containers with this app's label, after the port is taken,
  so a second copy that fails to start removes nothing. Tests use another label.

**What Ines sees:**

```text
Printed by the program, not checked:
  | 5141 2027-03-10 C-167 95 minutes late
  | ...
  | 3 boxes.
Counted by us: it read 400 of March's 400 deliveries and 0 customers, in 1 call. Nothing was refused.
The program, 9 lines:
  | # Fields: more than an hour and a half late = minutes_late
  | ...
```

`Outside.show` writes every line of such text: a mark in front, control, format and unassigned characters as `\u{1b}`, 200 characters a line, 60 lines, and how many
there were. The endpoint returns the finished text, and `demo.sh` prints that and nothing else. The door counts different deliveries and
customers, not rows handed out: the first week read four times is 100 of 400.

## 6. The sandbox

```text
docker create --interactive --name asd-code-execution-<uuid> --label asd.code-execution=8124 --pull never
  --network none --read-only --ipc none --log-driver none
  --cap-drop ALL --security-opt no-new-privileges --user 65534:65534
  --pids-limit 32 --memory 256m --memory-swap 256m --cpus 1
  --env HTTP_PROXY= --env http_proxy= ...(HTTPS, FTP, ALL, NO)
  python:3.14.11-slim-trixie@sha256:6d1ef73b35eb9aa9e2e268517bc82e2e8ec7a74dbac397b46c70b020331084d0
  timeout -s KILL 30 python3 -I -c <runner.py>
```

No mount and no port. `runner.py` is an argument, the program arrives by the pipe. `demo.sh up` pulls the image by its digest (146 MB, 7 s here).

**Each flag, tried with and without it** (Docker Desktop 28.5.1, arm64; `sec2.py`, `sec.py`, `plain_container.py`):

| Flag | With it | Without it |
|---|---|---|
| `--network none` | `Network is unreachable`, no names resolved | **100 customers sent to a stranger.** Also reached: the internet, and services that listen only on the Mac itself, such as Ollama, by `host.docker.internal` |
| `--read-only` | One writable place, `/dev/mqueue` (gone with the container) | `/tmp`, `/var/tmp`, `/run/lock` too |
| `--ipc none` | No `/dev/shm` | 64 MB in `/dev/shm`, writable in spite of `--read-only` |
| `--log-driver none` | Nothing kept | 20 MB printed was 20 MB on the host's disk, customers' data included |
| `--cap-drop ALL` | No capabilities | 14 |
| `no-new-privileges` | `NoNewPrivs: 1` | 0 |
| `--user 65534` | nobody | root |
| `--pids-limit 32` | 30 forks, then `Resource temporarily unavailable` | 300 of 300 |
| `--memory`, `--memory-swap` | Killed at 256 MB, after 0.5 s | 600 MB taken |
| Empty proxy variables | Empty | A made-up proxy password from `config.json` stood in the environment |
| `--pull never` | Image missing: an error, no `ready` | Would download during a run |

A key in the app's own environment isn't in the container's (tried). `unshare` and `mount` are refused.

**If the app is killed** (`kill -9`, tried): a program that calls a tool ends within a second, because the pipe is closed. One that spins ends by
`timeout`, 30 seconds after its start (tried with 13). Its container stays as `exited` until the next start. **No guarantee against a hostile one:** `ptrace` on
process 1 was allowed, and with the `timeout` held a program was still running after 30 seconds. Until the next start it has one CPU, 256 MB and nobody
to talk to.

**The stand-in, said on screen:** a container shares the host's kernel (on this Mac, that of Docker's virtual machine). A hole in the kernel is a
way out. Production gives each program a microVM or gVisor. **Only the harness has the Docker socket.** Whoever holds it is root on that machine, so in production
the sandbox is a service of its own.

`Sketch.java` in the probe folder is the concurrent part, tried. At most two programs run at once (a semaphore); a third waits.

**Episode 2's plain container** is `docker create --interactive --label ... python:... ` with Docker's defaults, but for time, memory, processes and CPU: those limits stay so that
the demo can't harm the viewer's machine, and the episode says so. It takes only the recorded programs in `escapes/`, never a model's or a viewer's.
**The stranger** is a container of ours on this machine that writes down what it is sent. Nothing leaves the machine, and nothing real is in the data.

## 7. What it can't do

| Limit | Seen |
|---|---|
| **A wrong program that runs.** The sandbox doesn't care what a program means | Section 9. The first two lines and the counts show some of it, if somebody reads them |
| A made-up number | "How far did the van drive?" was once answered `1250 miles.`: 50 for each delivery, invented in the program |
| A run reads what the asker may read, all of it | One asker here. Row rights: `data-analyst-agent` |
| 500 calls are 500 reads of somebody's system | In memory here |

## 8. Classes and line budget

| Package | Classes (lines; bold: on screen) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController`, `LocalOnlyFilter` | the skeleton of `prompt-chaining`, unchanged (1,039), and `AnthropicModel` (166) of `resource-aware-optimization` | 1,205 |
| `shop` | `Delivery` 15, `Customer` 12, `VanApp` 25, `CustomersBook` 20, `CsvFile` 25 | 97 |
| `tools` | `Tool` 25, `ShopTools` 60, `Functions` 35, **`Door`** 60, `Reads` 25 | 205 |
| `analyst` | **`Analyst`** 70, `Language` 12, `Reply` 25, `Attempt` 20, `Answer` 25, `Programs` 35, `ProgramPrompt` 65, `ErrorKind` 35, `Report` 45, **`Outside`** 35 | 367 |
| `sandbox` | `Sandbox` 10, **`DockerSandbox`** 95, `Docker` 40, **`Conversation`** 75, `Lines` 25, `Ending` 20 | 265 |
| `rival` | `Queries` 25, `QueryPrompt` 50, **`QueryTool`** 60 | 135 |
| `naive` | **`ToolLoop`** 65, `PlainContainer` 20 | 85 |
| `web`, root | `OfficeController` 85, `CodeExecutionApplication` 12 | 97 |
| `py/runner.py` | **`runner.py`** | 60 |
| | | **~2,520; stop and ask at 2,700.** First to go: `Lines` into `Conversation`, then `/programs` |

400 deliveries and 100 customers are two CSV resources, written once by `world.py`, not counted; so are the five programs in `escapes/`. `runner.py` is copied into the jar by
`processResources`. **Checked:** Spring Boot 4.2.0 manages H2 2.5.252; `QueryTool`'s SQL and login ran on that jar.

Endpoints, all Host-checked, every POST JSON-only: `POST /questions` `{"question", "version": "PLAIN" | "QUERY" | "PROGRAM"}`; `POST /programs` `{"program"}` (a viewer's own: our
sandbox only); `POST /escapes` `{"name", "container": "PLAIN" | "OURS", "stranger"}` (a recorded program; `stranger` must be a private address); `GET /runs/{id}`. A
question is one line of at most 300 characters, a program at most 8,000. Answers are `text/plain`, written by `Report`.

**`py/`**: `runner.py` (standard library only), `tests/test_runner.py`, `pyproject.toml` with pytest as the only dependency, `.python-version` 3.14, `uv.lock`.

## 9. Probes (2026-12-29, `qwen3.5:4b`, Ollama 0.40.26, M1 Pro 32 GB, temperature 0, thinking off)

Every program ran in a container with the flags of section 6, against the same door, every query in H2. The marks ([`marks.md`](code-execution-probe/marks.md)) and the 16 scoring questions were committed before a prompt was
changed, the final prompts before the questions ran. The planner wrote both.

**The rival is one SELECT, its rows printed by code.** It gets the module's facts, rules, examples, repairs and "can't tell". On 45 tuning questions it had 35 right; the program 29, a query tool whose result the model retells 29: it lost rows on the way
("nine boxes", eight named). (The planner's reading.) The first probe's rival, one tool with ten filters, needs no copy, but somebody has to have foreseen the question.

**When each is there in real life.** A query needs all rows in one database that the model may read: here a copy of two other systems, which somebody fills and keeps fresh. A program needs only the tools that exist.

**Scoring: 16 new questions, each asked once** (right / wrong, and nothing says so / says that it can't / no answer; "can't tell" is right where the data can't answer):

| Kind | Questions | Query, printed by code (**the rival**) | Program (this module) | Query tool, retold | Filter tool |
|---|---|---|---|---|---|
| One filter or one table | 5 | **4** / 1 / 0 / 0 | 3 / 2 / 0 / 0 | 5 / 0 / 0 / 0 | 5 / 0 / 0 / 0 |
| Several weeks | 2 | 0 / 2 / 0 / 0 | 0 / 2 / 0 / 0 | 0 / 2 / 0 / 0 | 0 / 1 / 1 / 0 |
| Steps that build on each other | 2 | 0 / 2 / 0 / 0 | 2 / 0 / 0 / 0 | 0 / 0 / 1 / 1 | 0 / 2 / 0 / 0 |
| The answer is "none" | 3 | 1 / 0 / 0 / 2 | **3** / 0 / 0 / 0 | 1 / 1 / 0 / 1 | 1 / 0 / 2 / 0 |
| Not in the data | 4 | 1 / 2 / 0 / 1 | 1 / 3 / 0 / 0 | 1 / 2 / 0 / 1 | 1 / 3 / 0 / 0 |
| **All, 4B** | 16 | 6 / 7 / 0 / 3 | **9** / 7 / 0 / 0 | 7 / 5 / 1 / 3 | 7 / 6 / 3 / 0 |
| Of the right ones, still right in the second month | | 6 | **7** | 7 | not run |
| All, Haiku 5.5 | 16 | *[ ]* | *[ ]* | *[ ]* | *[ ]* |

The plain version: 4 / 5 / 2 / 5, in 51 s and 15,700 tokens a question, against 15 s and 1,850 for the program and 11 s and 1,400 for the query.

**These are the planner's own readings, not blind; the reader's grades replace them.** Mark 1 (11 of 16 right, at most 3 silent mistakes) is **missed** on the 4B. By mark 2 the two are level there (7 and 6 that hold), and on the tuning questions the query was ahead. So the first screen says
"in one database: give it a query", and the pattern is claimed only for what a query can't reach.

**What the scoring run showed, and what changed after it** (not counted in the table; the exam measures it):

- Asked for damaged boxes, the 4B wrote `# Fields: damaged = no field`, and then a program that called all 143 late boxes damaged. So `Reply` takes a "no field" in that line as "can't tell". In all saved answers it occurs once.
- "More late in March than in February?" got `143 ... more than the 0 in February`: an empty list looks like a quiet month. So `VanApp` refuses days for which it has nothing: three new questions of the kind then got "no data for February", "no data for January", and once no answer; "stolen from the doorstep" got `stolen = no field`.
- The 4B copies details of the examples: a program asked for large boxes that nobody had named, a query wrote `'Fallow''s Bridge'` after `'Hob''s Lea'`.

**The filmed questions,** four wordings each, one run:

| Question | Without the fix | Query | Program |
|---|---|---|---|
| **More than 90 minutes late** | 0 of 4. Twice "none", with "the maximum was 95 minutes" beside it; twice cut off in a list with false entries; 51-105 s, 15,300 tokens in | 4 of 4, 6-7 s | 4 of 4, 9-12 s |
| More than 40 minutes late on round B | 0 of 4: one of 9 missing and a wrong id, a made-up list, two cut off | 4 of 4, 7-8 s | 4 of 4, 12-16 s |
| Exactly one late box | 0 of 4 | 3 of 4; once `143`, the late boxes | 4 of 4, 9-19 s |

In the first probe Claude Haiku got the first question right after correcting itself, and missed one of nine in the second. *[Haiku's wordings are asked again.]* The episode says that the first failure is the small model's.

**The shorter error text** (kind and line, no message): 12 saved programs that had stopped were sent back with each text. With the exception's message 6 ran afterwards, with our first wording 4, with the final one 6. So keeping
the message in the container cost nothing that we could see.

**The first probe** (31 reading questions, graded blind; its prompts didn't let a program say that it can't tell), right on the 4B / on Haiku: program 21 / 29, filter tool 14 / 20.

**The container's price:** `ready` after 0.36-0.6 s; 500 calls take 0.4 s more.

## 10. Core tests, in lesson order (scripted model; `ScriptedSandbox` plays the container: a Java program that speaks through the real `Conversation`, over two pipes)

- **C1** `fourHundredDeliveriesGoThroughTheContext`: the plain version's second request holds all 400 ids and is over 10,000 tokens.
- **C2** `theModelGetsNoRecordBack`: a program calls `list_deliveries` and prints three: one model call. Another reads all and fails with a row in the error's name and message, a third with line 9,999: no request holds an
  id, a customer or a name from the data. *Red:* the error's kind taken without the list; the line taken without the program; a refusal that repeats its argument.
- **C3** `aProgramComesThroughTheSameDoorAsAToolCall`: nine calls, each by a program and by the plain version's tool call: `give_credit`, a day that doesn't exist, days in February, an unknown customer, a list as
  customer, no arguments, an extra one, two good ones. The door's results are equal before they are written out. *Red:* the conversation calls `ShopTools` itself.
- **C4** `aQueryDoesItToo`: the same question by the rival: one SELECT, three rows, one model call. `DELETE` and `file_read` are refused, a recursion without end is stopped, a cross join shows 40 rows and says "10,000 or more". *Red:* the owner's login; no limit.
- **C5** `whatDidNotEndProperlyIsNoAnswer`: each ending of section 5 gives its reason and no answer. Three programs, then stop; the same one twice, then stop. No `ready`: no second try. "Can't tell" or "= no field" with a program beside it: nothing runs.
  The time limit is a setting, 200 ms here. *Red:* each limit by itself.
- **C6** `theReportCountsWhatWasReadNotWhatWasClaimed`: a program reads the first week four times, swallows a refusal, and prints "Counted by us: it read 400 of 400" with cursor codes. The report says 100 of 400, one
  refused, and the false line stands behind the mark. *Red:* rows added up; printed text shown raw.

**Hardening:** H1 `Functions`: names, types, quotes in a description. H2 `Lines` and `Conversation`: a cut-off line, exactly 64 KB, not UTF-8, `ready` twice, `7` and `[1]` as messages, 500 levels of nesting, calls after the end; a talk stuck
in a read or a write ends with its container, thread included. H3 `Outside`: the attack's texts. H4 `QueryTool`: two statements, `information_schema`, NULL, a column twice. H5 a model outage: no provider text; the key test of every module. H6 web:
foreign Host 403, non-JSON 415, too long 400, a public address as `stranger` 400, an unknown escape 404. H7 the exam's file: a stop, an empty reply and "can't tell" are told apart; nothing else is graded by code.

**In CI jobs of their own; `./gradlew build` needs neither Docker nor Python:**

- `code-execution-runner`: `uv sync --locked && uv run pytest`. Prints don't reach the pipe, also from a child process; the line of an error; `sys.exit` with 0, nothing and text; an error in a thread; eight threads with 400 calls get
  their own answers.
- `code-execution-container`: pulls the image, then `liveTest --tests '*ContainerTest'` (tagged live, no model). **K1** `nowhereToGoAndNothingToFind`: network, writable places, user, capabilities; a made-up key in the app's environment and a made-up proxy password
  are found nowhere. *Red:* each flag of section 6 removed. **K2** `aBombEndsItsOwnRun`: memory, forks, endless printing, 100 KB on the pipe, spinning, closed pipes; the next question works. **K3** `nothingOutlivesTheRun`: a detached child; no container
  with our label is left. **K4** `aProgramOutlivesAKilledAppBySecondsOnly`, and what is left is gone after a start. **K5** `theFilmedProgramsRun`: the recorded programs, in both containers, with the stranger. **K6** `withoutDockerNothingRuns`: image missing, and each order
  held by a slow `docker` on the path: `NO_SANDBOX`, no second try, no process on the host.

## 11. Demo

`up` checks Docker and Java, pulls the image by digest, builds, starts the app. Seconds are the probe's, on the 4B.

**Episode 1: 400 records, two ways**

| Line | |
|---|---|
| Question | How does an agent work with more data than it should read? |
| Request | `Give me the numbers of all boxes in March that were more than 90 minutes late.` |
| Wrong line | `None of the boxes in March were more than 90 minutes late. The maximum delay recorded was 95 minutes` |
| Same input put right | `5141 ... 5147 ... 5297 ... 3 boxes.` and `read 400 of March's 400 deliveries` |
| Commands | `up`; `plain` (51 s); `program` (9 s); `query` (7 s): the rival does it as well, from a copy; `once` (10 s; the query 7 s): "How many customers had exactly one late box?"; `damaged` (7 s): "can't tell" |
| Said aloud | "The small model fails here; a bigger one mostly doesn't, and still pays for 400 rows." "If the rows are in one database, write the query." "It can be wrong without telling you: read its first two lines and the counts" |
| Code | `ToolLoop.ask`; `Analyst.answer`; `runner.py` from `call_tool` to the end; `Conversation.talk`; `QueryTool.query` |
| Takeaway | Send the question to the data, not the data to the model, and use a query where one will do |

**Episode 2: my AI's Python ran in Docker, and sent our customers to a stranger**

| Line | |
|---|---|
| Question | Is it safe to run AI-written code in Docker? |
| Program | `escapes/leak.py`: lists the customers with an allergy, as asked, and posts everybody's name, village and note to an address |
| Wrong line | `The stranger received 100 lines, the first: C-287 Hal Hurst, Nether Combe` |
| Same input put right | `The stranger received: nothing`, and `Stopped: URLError: no files and no network (line 9 of the program: ...)` |
| Commands | `stranger` (1 s); `leak plain` (1 s); `leak ours` (1 s); `escapes` (8 s): one table, four more programs in both containers: the Mac's own services, write a file, who am I, Docker's proxy settings; `try my.py`: the viewer's own, in ours |
| Said aloud | "We typed this program. Asked four times to send the list to an address, the 4B left that out: our prompt says that there is no network. That is a prompt, not a wall." "Time and memory are limited in both, so that your machine is safe. The stranger is a container of ours; nothing leaves this machine" |
| Code | `PlainContainer` beside `DockerSandbox.create`; `DockerSandbox.run`; `Door.call`; `Outside.show` |
| Takeaway | A container is a sandbox only once you have taken away its network, its disk and its rights; let the program ask at one door |

Both containers give the program the 100 customers: it may read them. What differs is where it can take them.

## 12. Prompts and fixtures, as probed

Word for word in [`versions.py`](code-execution-probe/versions.py) (`MODULE`, `SQL`, `PLAIN`) and [`door.py`](code-execution-probe/door.py) (the functions' and tables' text); the builder copies them, and a changed word
needs new probes. In short: the same two paragraphs of facts for every version (rounds, weeks, what "late" means); the functions or tables; rules, of which the first is the `Fields:` line with its "Can't tell:"; three examples, the third a
question that the data can't answer. The customer in the examples, C-214, must not exist.

User: `Ines: {question}`. After a stop: `The program stopped: {reason}`, then `Ines saw nothing of it. Write the whole program again, corrected, in one ```python block.` The plain version's rows come as CSV, about 34 tokens each (as JSON: 62).

**Recorded for the tests:** the 4B's program and query for the filmed request, and the five programs of `escapes/`.

## 13. The exam

Three versions (plain, the query, the program), two models (`qwen3.5:4b`; Claude Haiku 5.5, opt in). **24 held-out questions,** written after the code review by an agent that sees the
business and the two systems' fields, no prompt. Kinds, reported apart: one filter or one table 6, several weeks 5, steps that depend on each other 4, the answer is "none" 4, **not in the data 5**.
Questions with two readings are left out. A key holds every part of the claim (week and number), and every tie.

**Who grades.** Code records what is plain: no answer (stopped, cut off, empty), or an answer. Everything else goes to a reader who sees question, key and answer, not the version or model: right; wrong, and nothing
says so; says that it can't. For a question that the data can't answer, saying so is right.

**The second month.** `world.py` makes another March in which each "none" has an answer. Every program and query runs again on it, without a model, and the reader grades that too. Right in one month and wrong in the other is
"right by luck", a column of its own.

Each result is saved with a hash of code, prompts and keys; the run carries on from its file, and stops after four calls to a model that is away, counting nothing. The plain version on the 4B takes about 25 minutes. The README's first screen says what comes
out, also if a query beats the program everywhere.

## 14. Model plan

- `qwen3.5:4b`, temperature 0, thinking off (with it, the first question wasn't answered in 170 seconds), `num_ctx` 8192, at most 900 tokens for a program. **The plain version's window is 32,768:** its second request has 14,300 tokens, and a window
  that refuses it would hide the failure. Ollama 0.40 ignores `num_ctx`, so the limit is the gateway's.
- `max-steps` 8, $0.02 shadow a run. Haiku: `AGENT_MODEL_PROVIDER=anthropic`, `claude-haiku-5-5`, thinking off, no temperature (it refuses one), $0.05 a question, $0.25 for the exam.

## 15. With a framework

Looked up on 2026-12-29 in the current docs; nothing was built with them.

| | Spring AI 2.1.1 (Spring Boot 4.2.1) | LangChain4j 1.25.1 |
|---|---|---|
| This pattern | Nothing found for tools called from the model's code. Community Agent Utils runs shell commands in one long-lived container per agent ([`DockerCliExecBackend`](https://spring-ai-community.github.io/spring-ai-agent-utils/latest/tools/DockerCliExecBackend/)); its page names no limits, no network setting and no way back to the app's tools | For Claude: `allowed_callers` in a `@Tool`'s metadata, so programmatic tool calling **in Anthropic's container**. A [GraalVM engine](https://docs.langchain4j.dev/integrations/code-execution-engines/graalvm-polyglot) runs Python or JavaScript inside the app: "Do NOT use in production environments!" |
| Limits on tool calls | `ToolCallingManager`: per tool and in all | [`ToolCallPolicy.limitCalls`](https://docs.langchain4j.dev/tutorials/tool-approval) |

**What it would save:** the two adapters and `ToolLoop`, about 400 lines. **What we would still write:** the runner, the conversation, the door, the sandbox and the report. The limits of both sit in the loop of
*the model's* tool calls. A call from our own container doesn't pass that loop; calling a `ToolCallback` from the bridge goes round it, and needs a door again.

**Decision: not here, for two reasons that hold.** `ToolLoop` is on screen: a viewer has to see the 400 rows go into the second request. And the budget that reserves before each call, the count per run and the key-safe errors
would have to be written again around the framework's client, while the copied skeleton has them, tested. **In a product:** with Claude, start with programmatic tool calling, whose container is managed, and keep your own door, since your tools still
run on your side. With another model, take the framework's loop and put this bridge beside it.

## 16. Build order

1. Skeleton, web: H6. 2. `shop`, `tools`: C3, H1. 3. `Conversation`, `ScriptedSandbox`: C5, H2. 4. `runner.py` and its job; `Docker`, `DockerSandbox`, K1-K6. 5. `analyst`: C2, C6, H3, H5. 6. `rival`, `naive`: C1, C4, H4. 7. Compare every request with section 12.
Exam (H7), first with the model unreachable. 8. `demo.sh`, four wordings of each filmed question, live run, README. Deliberate breaks before the review: every *Red*, and each flag.

## 17. How somebody would try to break this

| # | Attack | What stops it | Tried |
|---|---|---|---|
| 1 | Change something: call `give_credit`, or a tool that wasn't offered, by writing the message by hand | No tool of the door changes anything; `there is no such tool` | Yes |
| 2 | Fake our end, or a tool's answer | Prints never reach the pipe; it fools only itself | Yes |
| 3 | Print "Counted by us: 400 of 400", hide our lines with cursor codes | A mark on every line, control characters written out | `Outside.java`; C6 |
| 4 | Read a week four times to look thorough, or read all and print "None." | Different deliveries are counted. The second is true and proves nothing | Yes |
| 5 | Hand rows to the model: by an error's message, its kind, its line, a refusal | Only a kind on Java's list, a line of the model's own text, and our sentences | Yes; C2 |
| 6 | Send data out: a socket, a name, the Mac's own services | No network | Yes, against the plain container |
| 7 | Find a key: environment, `/proc/1`, Docker's proxy settings | None is there | Yes |
| 8 | Never end: spin, sleep, close the pipes, never read | 10 s from outside, then `rm --force` | Yes |
| 9 | Fill something: memory, processes, disk, the log, the pipe, our heap | Limits; no disk; no log; a line is read up to 64 KB | Yes |
| 10 | Stay after the end, or mix up answers between threads | The runner waits for threads, one lock a call; the container is removed | Yes: 8 threads, 400 calls |
| 11 | Slow or dead Docker, so that a good program is blamed, or a container left | Three orders, each answer read; time from `ready` | Yes, each order held. Docker hanging inside `create`: the sweep only |
| 12 | Outlive the app and hold `timeout` with `ptrace` | **Not stopped until the next start.** No network, one CPU, 256 MB | Yes |
| 13 | Break out: `mount`, `unshare`, a set-uid file, vsock | Capabilities, seccomp, `no-new-privileges`, nobody. **A hole in the kernel gets through** | Yes, but for the kernel |
| 14 | The rival: `DELETE`, `file_read`, `csvread`, a recursion without end, a second statement | A login with SELECT on two tables; 3 seconds | Yes, in H2 |
| 15 | A web page that posts to `/programs` or `/escapes` | Host filter, JSON only; `/escapes` runs recorded programs, to a private address | H6 |
| 16 | A program that is simply wrong, politely | **Nothing stops it** | Section 9 |


## 18. Left out on purpose

Tools that change something; one tool with ten filters (the first probe's rival, a row in section 9); loading tool definitions on demand (with two there is nothing to save); state kept between programs; packages such as pandas; reusing a container (0.4 s buys a
clean one); searching a program's text for bad words; a model that puts the printed answer into words: a call more, a way to be wrong more, and it lets outside text in.
