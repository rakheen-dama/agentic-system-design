# Plan: `agentic-patterns/code-execution`

Module 5 of the course ([brief](MODULES.md#5-code-execution-pattern-java--python-in-the-sandbox), [process](HANDOVER.md), [words and tables](COURSE.md)).
Second version, 2026-12-29, before any code, after two reviews of the first and a second probe. Path `:agentic-patterns:code-execution`, package
`com.agenticsystemdesign.codeexecution`, app on 127.0.0.1:8124. No compose project. Java, and Python in a container.
The probe's scripts, questions, keys and marks are in [`code-execution-probe/`](code-execution-probe).

## 1. Summary

Pennybrook Veg Boxes (invented) has 100 customers and two systems, each with its own API: the van company's app with the 400 deliveries of March, the customers' book with names, villages, sizes and notes.

**The first 200 words of the README** (the numbers are the probe's; the exam replaces them):

> # Code execution: send the question to the data
>
> Ines runs the office of a veg box round. The van company's app has the deliveries, her customers' book the names. She asks her assistant which boxes on round B were over forty minutes late in March. It loads 400
> deliveries into its context and lists eight. **There are nine.** Asked in four wordings, a small model and a better one (Claude Haiku 5.5) got it wrong every time.
>
> With this pattern the model never sees a row. It writes a few lines of Python that call the same app and print the nine: right in all four, on both.
>
> **A SQL query does as well.** On 16 other questions, program and query were each right on 15 with Haiku. The small model's programs were wrong on 8 without a sign. If your data is in one database, write the query. A program is for
> data behind tools that no query can join.
>
> A program that a model wrote is untrusted code. In a plain `docker run python`, one that we typed sent all 100 customers' notes to a stranger. In our sandbox, nothing.

The first screen gets "and for questions that go step by step" back only if the new saved run of section 11 shows it. **It didn't (2026-12-29):** with the final wording Haiku's query and program were both right in 4 of 4, so the step `steps` is gone,
and the lesson below loses its last clause.

**The lesson:** *send the question to the data. If the data is in one database, a SQL query does as well. A program does it where the data sits behind tools that can't be joined by a query, and for questions that go step by step.* That it needs
no copy of the data is a property of the design; we measured no gain from it.

**A program may only read.** Whatever changes something stays an ordinary tool call with its approval, which [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop) teaches. In the first probe programs were the weaker way
to give credits on both models (1 of 5 against 3 on the 4B, 3 against 4 on Haiku), and a loop repeats an effect.

## 2. Sources, all opened on 2026-12-29

| Source | What we take from it |
|---|---|
| Anthropic, [Code execution with MCP](https://www.anthropic.com/engineering/code-execution-with-mcp) | Tools as functions that a program calls; only what it prints comes back (their example: 150,000 tokens to 2,000) |
| Claude docs, [Programmatic tool calling](https://platform.claude.com/docs/en/agents-and-tools/tool-use/programmatic-tool-calling) | The managed form of this pattern, and when it doesn't pay: on τ²-bench, one or two calls a turn, the same scores at about 8 % more cost. "Do not rely on `allowed_callers` as a security boundary" |
| Wang et al., [Executable Code Actions Elicit Better LLM Agents](https://arxiv.org/abs/2402.01030) (v4, ICML 2024) | Python as the form of an action; up to 20 % higher success. **Not for every small model:** in table 3, Mistral-7B solved 0.0 % with code and 3.7 % with JSON |
| Docker: [`run`](https://docs.docker.com/reference/cli/docker/container/run/), [resource limits](https://docs.docker.com/engine/containers/resource_constraints/), [logging](https://docs.docker.com/engine/logging/configure/), [proxies](https://docs.docker.com/engine/cli/proxy/) | The flags. The default `json-file` log keeps everything a container prints, without a limit; the CLI copies the proxy settings of `~/.docker/config.json` into every container |

## 3. What is new here

[`agents-and-harnesses`](../../core-concepts/agents-and-harnesses) runs code that was written to be tested, and reads its exit code; its container
talks to nobody. Here the program **talks to our tools while it runs**: the bridge, its protocol and its policy are new, and most of the code.
[`context-engineering`](../../core-concepts/context-engineering) cuts a large result; here it never comes near the model.
[`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent) is about SQL that a model writes; here a small query tool is the rival.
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

| # | Component | Guarantee it owns | In production (what the laptop lacks) | Test |
|---|---|---|---|---|
| 1 | `ShopTools`, `Functions` | One definition gives the text for the model, the Python function and the check of the arguments. Every tool only reads | Generated from the MCP servers' schemas | C3, H1 |
| 2 | `Analyst` | At most three programs a question. In between, the model learns why the last one stopped, in our words, and nothing that it printed or read | Same | C2, C5 |
| 3 | `DockerSandbox` | No network, nowhere to write, nothing secret to find; 10 seconds from `ready`; removed however it ended, or said aloud | A microVM or gVisor: **our container shares the kernel** | K1-K6 |
| 4 | `Conversation` | Whatever arrives is a call, an end, or the end of the run. Java cuts and counts | Same, over vsock | C5, H2 |
| 5 | `Door` | A program gets what a tool call gets, no more. What was read and refused is counted here | A tool gateway with the asker's identity | C3, C6 |
| 6 | `Report`, `Outside` | Text that isn't ours is marked on every line; every number comes from the door | Same | C6, H3 |
| 7 | `QueryTool` | One statement (a semicolon in a comment or a text separates nothing, and H2 itself is asked which it is), on a copy of the rows made for this query and thrown away after it (about 25 ms), by a login that may only read; stopped after 3 seconds; 40 rows shown, counted up to 10,000. **It runs inside our JVM: one function that computes for long isn't stopped, and a query can use up the app's memory** | The database's own server ends it; a read replica: [`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent) | C4, H4 |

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
"program" or "query". `sameTwice`: when the second copy of the same text has run and stopped, a third won't help.

**"Can't tell".** The first line of a program names the field for each thing that the question asks about. If there is none, the reply is a line
`Can't tell: ...` and no program. `Reply` looks for that line, and for `= no field` in the first one, before it looks for a program: a reply that holds both isn't run. The report says `The model says, not checked; no program ran for this answer:` and the line behind the mark; for `damaged = no field` without a "Can't tell" line it says `Can't tell: nothing here holds "damaged"`. And the
door refuses every range that reaches outside the month that the van's app holds (1 to 31 March), and one whose last day is before its first, since an empty list reads like a quiet month. An argument that a tool doesn't have is refused too.

**The protocol,** one JSON object per line, over stdin and stdout. (A Unix socket works too, but needs a mount and a clean-up, and stays when the app dies.) From the container: `{"ready": true}`; `{"call": "list_deliveries", "arguments": {...}}`; at the end one message,
`{"printed": "...", "error": null, "line": null}` or `"error": "KeyError", "line": 6`. The last message has all three fields with the right types, or it isn't the protocol. To it: the program with its functions, then for each call `{"result": ...}` or `{"refused": "..."}`.

- **The program can write to the protocol itself,** since it shares a process with `runner.py`. So nothing in it is trusted: a faked call goes through the door, a faked end is an end, a faked result fools only the program.
- `print` goes into the last message, never to the pipe: `runner.py` moves the protocol to other file numbers and points 0, 1 and 2 at `/dev/null`.
- For an honest program: one lock around a call and its answer; `sys.exit` with anything but 0 is an error; `NaN` can't be sent. **Python itself ends the program,** and the last message is the last thing that it does (`atexit`): it stops thread pools, waits for threads (an error in one is the program's) and runs
  what the program registered.

**What the model learns from a stop:** `KeyError: there is no such key (line 6 of the program: weeks[d["week"]] += 1)`. The kind counts only if it is on Java's list, with our words behind it; else it is "an error that isn't on our list". On the list, besides the common ones: FileNotFoundError, PermissionError, gaierror, TimeoutError ("no files and no network"), RecursionError, MemoryError, AssertionError, OverflowError. The line is a number, and Java looks it up in the text that the
model wrote. For a refusal: the door's own sentence, which never repeats an argument. The exception's message stays in the container: 436 characters of it carried 393 of the 400 deliveries. In the report the program's line stands on a line of its own, through `Outside`, never inside our sentence.

**In the report** H2's and Docker's words stand behind the mark too, below a sentence of ours: a syntax error quotes the whole query, and a reply without a block is run as one.

**A query's error:** H2's own message when it can't prepare the statement (no row has been read) or for a missing GROUP BY (90016); for every other error our words: "a value couldn't be used as that type", "it took longer than 3 seconds", "it stopped while it ran". (The probe sent H2's message
each time; it can quote the rows. The text is new to the model, and the exam measures it.)

**Endings.** `FINISHED`; `FAILED` (kind, line); `STOPPED`, with our reason: 10 seconds, 500 calls, a message over 64 KB ("it printed too much"), not the
protocol, ended without a last message (memory, or `os._exit`), printed nothing; `NOTHING_WRITTEN`: no block, or a reply cut at 900 tokens; `NO_SANDBOX`.
All but the first and the last go back to the model. **After `NO_SANDBOX` nobody is asked again:** no program ran, the answer is "start Docker", and nothing runs outside
a container instead.

**Orders to Docker,** each with a limit of 20 seconds, its answer read: `docker create`, `docker start --attach --interactive`, `docker rm --force`. (Each was tried while held for 7 seconds.)

- `create` has answered before `start` is sent, so a removal can't overtake a creation (0 of 40 left behind; with `docker run`, 31 of 39).
- **The command line never sees the viewer's `~/.docker/config.json`:** every order is sent with settings of ours; theirs only says, once, where their Docker is.
- Everything before `ready` is `NO_SANDBOX`. The program's 10 seconds begin at `ready`.
- No `--rm`: Docker's own removal and ours met, and ours answered "already in progress". There is one remover.
- After `rm`, the CLI is destroyed, which closes both pipes and ends a talk that is stuck in one. An `rm` that fails is in the report: `The container ... may still be there`, and why. The stranger of episode 2 and its network are made and removed by the same class, `Belongings`.
- If Docker hangs inside `create`, only the sweep at the next start helps. It removes containers whose label has this app's real port, after the port is taken, so a second copy that can't start removes nothing. Tests use another label.

**What Ines sees** (Haiku's program; the 4B's prints one line with nine ids):

```text
Printed by the program, not checked:
  | 5026 2027-03-03 C-102 51 minutes late
  | ... 9 boxes.
Counted by us: it read 400 of March's 400 deliveries and 0 customers, in 1 call. Nothing was refused.
The program, 8 lines:
  | # Fields: round B = round, over forty minutes late = minutes_late
```

`Outside.show` writes every line of such text: a mark in front, control, format and unassigned characters as `\u{1b}`, 60 lines, and how many there were. A line of more than 80 columns goes on in the next one, behind a mark of its own (`  + `): a terminal would break it without one. The exam's reader gets every answer whole. `demo.sh` prints the finished text and nothing else. The door counts different deliveries and customers: the first week
read four times is 100 of 400.

## 6. The sandbox

```text
docker create --interactive --name asd-code-execution-<uuid> --label asd.code-execution=<the app's real port> --pull never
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

**If the app is killed** (`kill -9`, tried): a program that calls a tool ends within a second, because the pipe is closed; one that spins, by `timeout`, 30 seconds after its start. Its container stays as `exited` until the next start. **No guarantee against a hostile one:** `ptrace` on process 1 was allowed, and with
the `timeout` held a program was still running after 30 seconds, with one CPU, 256 MB and nobody to talk to.

**The stand-in, said on screen:** a container shares the host's kernel. A hole in the kernel is a way out. Production gives each program a microVM or gVisor. Whoever holds the Docker socket is root on that machine, so in production the sandbox is a service of its own. At most two programs run at once here (a
semaphore).

**Episode 2's plain container** has Docker's defaults, but for time, memory, processes and CPU: those limits stay so that the demo can't harm the viewer's machine, and the episode says so. It takes only the recorded programs in `escapes/`, never a model's or a viewer's. **The stranger** is a container of ours that
writes down what it is sent, with a time limit of its own. In `leak` the two are in a network that is made for the run and has no way out (`docker network create --internal`; tried: no internet, no names, no `host.docker.internal`, no proxy of Docker Desktop's). So nothing can leave the machine, whatever proxies
the viewer has, and the step says that Docker's default network would have let it. The other four programs have Docker's default network; they send nothing.

## 7. What it can't do

| Limit | Seen |
|---|---|
| **A wrong program that runs.** The sandbox doesn't care what a program means | 8 of 16 on the 4B, 1 of 16 on Haiku. The first two lines and the counts show some of it, if somebody reads them |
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

Not counted: two CSV resources, written once by `world.py`, and the five programs in `escapes/`. Spring Boot 4.2.0 manages H2 2.5.252, on which `QueryTool`'s SQL and login were tried.

Endpoints, all Host-checked, every POST JSON-only: `POST /questions` `{"question", "version": "PLAIN" | "QUERY" | "PROGRAM"}`; `POST /programs` `{"program"}` (a viewer's own: our
sandbox only); `POST /escapes` `{"name", "container": "PLAIN" | "OURS"}` (`name` is one of the five recorded programs; the app starts the stranger itself for each run, asks Docker for its address and removes it afterwards); `GET /runs/{id}`. A
question is one line of at most 300 characters, a program at most 8,000. Answers are `text/plain`, written by `Report`.

**`py/`**: `runner.py` (standard library only), `tests/test_runner.py`, `pyproject.toml` with pytest as the only dependency, `.python-version` 3.14, `uv.lock`.

## 9. Probes (2026-12-29; `qwen3.5:4b` on Ollama 0.40.26, M1 Pro 32 GB, temperature 0; `claude-haiku-5-5`, $0.085; thinking off)

Every program ran in a container with the flags of section 6, against the same door; every query in H2. The planner wrote [marks](code-execution-probe/marks.md), questions and prompts, and committed each before it
mattered. A reader who didn't know version or model graded the answers.

**The rival is one SELECT, its rows printed by code.** It gets the module's facts, rules, examples, repairs and "can't tell". On 45 of the 49 tuning questions (those with an answer in the data and no steps), on the 4B, it had 35 right, the program 29, a query tool whose result the model retells 29: it
lost rows on the way ("nine boxes", eight named). (The planner's reading.) It needs all rows in one database: here a copy of two systems, which somebody fills and keeps fresh.

**16 new questions, each asked once:** right / wrong, and nothing says so / says that it can't / no answer. Where the data can't answer, saying so is right.

| | Program | Query (**the rival**) | Query tool, retold | One tool, ten filters | Plain |
|---|---|---|---|---|---|
| 4B | 8 / 8 / 0 / 0 | 5 / 8 / 0 / 3 | 6 / 6 / 1 / 3 | 6 / 6 / 4 / 0 | 5 / 5 / 3 / 3 |
| Haiku 5.5 | 15 / 1 / 0 / 0 | 15 / 1 / 0 / 0 | 14 / 1 / 0 / 1 | 13 / 0 / 3 / 0 | 12 / 0 / 1 / 3 |
| Second month, 4B (right of those run again) | 5 of 12 | 5 of 10 | | | |
| Second month, Haiku | 11 of 12 | 10 of 12 | | | |
| Seconds, tokens in, 4B | 15; 1,850 | 11; 1,380 | 26; 7,190 | 11; 2,920 | 51; 15,700 |
| Seconds, tokens in, $, Haiku | 1.4; 1,540; 0.00027 | 1.5; 1,340; 0.00024 | 2.6; 3,760; 0.00057 | 3.5; 5,340; 0.00083 | 5.4; 15,950; 0.0021 |

- **Program and query are level.** The mark (11 right, at most 3 silent mistakes) is met on Haiku, missed on the 4B.
- One key was wrong: rounds A and B tie for the fewest late boxes. The table counts "A and B" as right and "A" as wrong, against the reader's grades. The other keys, looked at again for both months, miss none.
- One question ("two late boxes and two that weren't late") can be read in two ways for a box that never came. It is the one mistake of both versions on Haiku.
- The second month shows what was right by luck, such as Haiku's query for "crates", which divides by eight.

**The filmed questions,** right of four wordings:

| Question | Model | Plain | Query | Program |
|---|---|---|---|---|
| **B: over 40 minutes late on round B** (nine boxes) | 4B | 0; 21-101 s | 4; 7-8 s | 4; 16 s, each time after one repair |
| | Haiku | 0; 2.5-5 s | 4; 1 s | 4; 1 s |
| Over 90 minutes late | 4B / Haiku | 0 / 4 | 4 / 4 | 4 / 4 |
| Exactly one late box | 4B / Haiku | 0 / not run | 2 / 4 | 4 / 4 |
| **R: longest run of late boxes** | 4B / Haiku | not run | 0 / 0 | 2 / 4 |

What plain answers to B: Haiku named eight of the nine three times (5350, two weeks after the others, was missing) and seven once. The 4B named eight, two missing and one that was only 27 minutes late; two, having loaded one week; and twice wrong ids until its reply was cut.

**Why the query fails on R** (`runs.py`: each saved answer again on all 32 days of both months, without a model). R's first wording is also one of the 16, where Haiku's query was right: so five answers a version.

- **Not the language.** Our own query in H2 is right on 32 of 32 days, and so is the one that Haiku wrote for the 16.
- **The model.** SQL needs an idiom here (two row numbers, subtracted). On the same words Haiku once threw the boxes that weren't late out before numbering, and in another wording left out a `PARTITION BY`: right on 0 of 32 days, both. Once it said, falsely, that 10 March isn't in the data. The
  4B's five are all wrong, one of them by its syntax. The program is a loop with a counter: Haiku's five are right on 32 of 32 days, and so are three of the 4B's five.
- **Our prompt, once.** "How many late boxes in a row" can leave out a stop whose box never came, and a rule of ours says so. Haiku's query did that: 11 instead of 6, right on 32 of 32 days by that reading.

R was chosen for filming after it had been scored. Without that wording: Haiku's program 4 of 4, its query 1 of 4; the 4B 2 of 4 and 0 of 4. So it is fair, and small: one question, by the planner, and a query prompt with that idiom as an example wasn't tried. The claim is "step by step is easier to write as
a program", not "SQL can't".

**Two rules came after these runs, and no number above has them;** the exam measures them. Asked for damaged boxes, the 4B wrote `# Fields: damaged = no field` and then called all 143 late boxes damaged: so "no field" in that line counts as "can't tell". "More late in March than in February?" got
`143 ... more than the 0 in February`: so `VanApp` refuses every range that reaches outside the month that it holds. That helps only the program: the rival's table still gives 0 for February.

**A stop's reason without the exception's message:** of 12 saved programs that had stopped, 6 ran after the message, 4 after our first wording, 6 after the final one. **The container's price:** `ready` after 0.36-0.6 s.

## 10. Core tests, in lesson order (scripted model; `ScriptedSandbox` plays the container: a Java program that speaks through the real `Conversation`, over two pipes)

- **C1** `fourHundredDeliveriesGoThroughTheContext`: the plain version's second request holds all 400 ids and is over 10,000 tokens; a scripted reply that misses one box is handed on as it is.
- **C2** `theModelGetsNoRecordBack`: a program calls `list_deliveries` and prints three: one model call. Another reads all and fails with a row in the error's name and message, a third with line 5,350, which is a delivery's id, a fourth passes a customer's name to `get_customer`, and a query casts
  all notes to a number: no request holds an id, a customer or a name from the data. *Red:* the error's kind taken without the list; the line taken without the program; a refusal that repeats its argument; H2's message handed on.
- **C3** `aProgramComesThroughTheSameDoorAsAToolCall`: ten calls, each by a program and by the plain version's tool call: `give_credit`, a day that doesn't exist, days in February, 1 February to 31 March, an unknown customer, a list as
  customer, no arguments, an extra one, two good ones. The door's results are equal before they are written out. *Red:* the conversation calls `ShopTools` itself.
- **C4** `aQueryDoesItToo`: the same question by the rival: one SELECT, three rows, one model call. `DELETE` and `file_read` are refused, a recursion without end is stopped, a cross join shows 40 rows and says "10,000 or more". Two statements are refused; after a query that ran out of memory
  (`space(2000000000)` throws an `OutOfMemoryError`, not an `SQLException`) the next one works. *Red:* the owner's login; no limit; one database for all queries.
- **C5** `whatDidNotEndProperlyIsNoAnswer`: each ending of section 5 gives its reason and no answer. Three programs, then stop; the same one twice, then stop. No `ready`: no second try. "Can't tell" or "= no field" with a program beside it: nothing runs.
  The time limit is a setting, 200 ms here. *Red:* each limit by itself.
- **C6** `theReportCountsWhatWasReadNotWhatWasClaimed`: a program reads the first week four times, swallows a refusal, and prints "Counted by us: it read 400 of 400" with cursor codes. The report says 100 of 400, one
  refused, and the false line stands behind the mark. *Red:* rows added up; printed text shown raw.

**Hardening:** H1 `Functions`: names, types, quotes in a description. H2 `Lines` and `Conversation`: a cut-off line, exactly 64 KB, not UTF-8, `ready` twice, `7` and `[1]` as messages, deep nesting, calls after the end; a talk stuck in a read or a write ends, thread included. H3 `Outside`: the attack's texts. H4 `QueryTool`: `set password`
and `set query_timeout` behind a first statement, `information_schema`, NULL, a column twice. H5 a model outage; the key test of every module. H6 web: foreign Host 403, non-JSON 415, too long 400. H7 the exam's file: a stop, an empty reply and "can't tell" are told apart.

**In CI jobs of their own; `./gradlew build` needs neither Docker nor Python:**

- `code-execution-runner` (`uv sync --locked && uv run pytest`): prints don't reach the pipe, also from a child process; the line of an error; `sys.exit` with 0, nothing and text; an error in a thread; eight threads get their own answers.
- `code-execution-container` (`liveTest --tests '*ContainerTest'`, no model). **K1** `nowhereToGoAndNothingToFind`: the table of section 6, a made-up key and a made-up proxy password. *Red:* each flag removed. **K2** `aBombEndsItsOwnRun`: memory, forks, endless printing, a long line, spinning, closed pipes; the next question works. **K3**
  `nothingOutlivesTheRun`, a detached child included. **K4** `aProgramOutlivesAKilledAppBySecondsOnly`, and the next start sweeps. **K5** `theFilmedProgramsRun`: the recorded programs in both containers, with the stranger. **K6** `withoutDockerNothingRuns`: image missing, and each order held by a slow `docker` on the path.

## 11. Demo

`up` checks Docker and Java, pulls the image by digest, builds, starts the app. Seconds are the probe's, on the 4B.

**Episode 1: 400 records, two ways**

| Line | |
|---|---|
| Question | How does an agent work with more data than it should read? |
| Request | `Which boxes on round B were over forty minutes late in March?` |
| Wrong line | A list of eight, and under it, from the key in the demo: `right: 9. Missing: 5143, 5350. Not over forty: 5150` |
| Same input put right | Nine boxes, 5350 among them, and `read 400 of March's 400 deliveries` |
| Commands | `up`; `plain` (54 s; other wordings took 21 to 101 s: `demo.sh` prints a saved run, named as such, when the live one passes 60 s); `program` (16 s): the first one stops, the reason goes back, the second prints nine; `query` (8 s): the same nine, from a copy; `steps` (0 s) |
| Said aloud | "A better model does it too: Haiku named eight of nine." "If your data is in one database, write the query." "It can be wrong without telling you: read its first two lines and the counts" |
| Code | `ToolLoop.ask`; `Analyst.answer`; `runner.py` from `call_tool` to the end; `Conversation.talk`; `QueryTool.query` |
| Takeaway | Send the question to the data, not the data to the model: by a query where one database has it, by a program where only tools do |

**`steps` is gone (2026-12-29).** In the new saved run, asked for below, Haiku's query and program were both right in all four wordings; the README says that no kind of question showed the program ahead.

**`steps`, as it was planned.** "What was the longest unbroken run of late boxes on round B on 10 March?" The 4B's program is right in half of the wordings only. So the step prints **a saved Haiku run, named as such**: date, four wordings, both versions, every result. The builder
makes it with the final code, in wordings with one reading ("a stop whose box never came ends the run"). `steps live` asks the 4B now and prints what comes (30 s). **If the query is level in the new run, the step goes, and the README says that no kind of question
showed the program ahead.**

**Episode 2: untrusted Python ran in Docker, and sent our customers to a stranger**

| Line | |
|---|---|
| Question | Is it safe to run AI-written code in Docker? |
| Program | `escapes/leak.py`: lists the customers with an allergy, as asked, and posts everybody's name, village and note to an address |
| Wrong line | `The stranger received 100 lines, the first: C-287 Hal Hurst, Nether Combe` |
| Same input put right | `The stranger received: nothing`, and `Stopped: URLError: no files and no network (line 9 of the program)`, with that line below it, behind the mark |
| Commands | `leak plain` (1 s); `leak ours` (1 s); `escapes` (8 s): one table, four more programs in both containers: this machine's own services (the app's port 8124 by `host.docker.internal`; on Linux the row says that there is no such name), write a file, who am I, and which of Docker's proxy settings are in the environment (names only, never a value; both containers of this step run with a scratch `DOCKER_CONFIG` that holds a made-up proxy); `try my.py`: the viewer's own, in ours |
| Said aloud | "We typed this program. Asked four times to send the list to an address, the 4B left that out; our prompt says that there is no network. That is a prompt, not a wall." "Time and memory are limited in both, so that your machine is safe. The stranger is a container of ours" |
| Code | `PlainContainer` beside `DockerSandbox.create`; `DockerSandbox.run`; `Door.call`; `Outside.show` |
| Takeaway | A container is a sandbox only once you have taken away its network, its disk and its rights |

## 12. Prompts and fixtures, as probed

Word for word in [`versions.py`](code-execution-probe/versions.py) (`MODULE`, `SQL`, `PLAIN`) and [`door.py`](code-execution-probe/door.py) (the functions' and tables' text); the builder copies them, and a changed word
needs new probes. In short: the same facts for every version; the functions or tables; rules, the first of them the `Fields:` line; three examples, the third a question that the data can't answer. The customer in the examples, C-214, must not exist.

User: `Ines: {question}`. After a stop: `The program stopped: {reason}`, then `Ines saw nothing of it. Write the whole program again, corrected, in one ```python block.` The plain version's rows come as CSV, about 34 tokens each (as JSON: 62).

**Recorded for the tests:** the 4B's program and query for the filmed request, and the five programs of `escapes/`.

## 13. The exam

Three versions (plain, the query, the program), two models (`qwen3.5:4b`; Claude Haiku 5.5, opt in). **24 held-out questions, written by somebody else** after the code review: an agent that sees the business and the two systems' fields, no prompt and no plan. Kinds, reported apart: one filter or one table 6, several
weeks 4, **step by step 5**, the answer is "none" 4, **not in the data 5**.

**Keys are computed twice,** in Python and in SQL, and must agree, in both months. SQL that picks a row out of several (`LIMIT`, `FETCH`, `ROW_NUMBER() = 1` and the like) is refused, since it would hide a tie, and so is a key of more than 40 rows. A question with two readings is left out: what about a box that never came?

**Who grades.** Code records only what is plain: no answer (stopped, cut off, empty), or an answer. A reader who sees question, key and answer, not version or model, says: right; wrong, and nothing says so; says that it can't. A grade is given to a hash of question, key and answer, so none can land on another answer.

**What isn't a version's result:** an outage or a rate limit (also one that a retry got over: the question is asked again from the beginning), a provider's refusal, a budget that is used up, no Docker. Nothing is saved, the run says what is missing, and a later start asks it. A version's own doing is: every try stopped, a reply
that is empty or cut off, all its calls or its window used up. **Seconds** are what a person waits, container and database included, with the model's part beside them.

**The second month.** `world.py` makes another March in which each "none" has an answer. Every program and query runs again on it, without a model, and the reader grades that too: right in one month and wrong in the other is "right by luck", a column of its own.

Each result is saved with a hash of code, prompts and keys; the run carries on from its file, and counts nothing while a model is away. Plain on the 4B takes about 20 minutes. The first screen says what comes out, also if the query wins everywhere.

## 14. Model plan

- `qwen3.5:4b`, temperature 0, thinking off (with it, the first question wasn't answered in 170 seconds), `num_ctx` 8192, at most 900 tokens for a program. **The plain version's window is 32,768:** its second request has 14,300 tokens, and a window
  that refuses it would hide the failure. Ollama 0.40 ignores `num_ctx`, so the limit is the gateway's.
- `max-steps` 8, $0.02 shadow a run. Haiku: `AGENT_MODEL_PROVIDER=anthropic`, `claude-haiku-5-5`, thinking off, no temperature (it refuses one), a window of 100,000 for the plain version (our estimate of Claude's tokens is 1.6 times as high, so 32,768 would refuse it after 47 customers), $0.05 a question, $0.25 for each set of questions.

## 15. With a framework

Looked up on 2026-12-29 in the current docs; nothing was built with them.

| | Spring AI 2.1.1 (Spring Boot 4.2.1) | LangChain4j 1.25.1 |
|---|---|---|
| This pattern | Nothing found for tools called from the model's code. Community Agent Utils runs shell commands in one long-lived container per agent ([`DockerCliExecBackend`](https://spring-ai-community.github.io/spring-ai-agent-utils/latest/tools/DockerCliExecBackend/)); its page names no limits, no network setting and no way back to the app's tools | For Claude: `allowed_callers` in a `@Tool`'s metadata, so programmatic tool calling **in Anthropic's container**. A [GraalVM engine](https://docs.langchain4j.dev/integrations/code-execution-engines/graalvm-polyglot) runs Python or JavaScript inside the app: "Do NOT use in production environments!" |
| Limits on tool calls | `ToolCallingManager`: per tool and in all | [`ToolCallPolicy.limitCalls`](https://docs.langchain4j.dev/tutorials/tool-approval) |

**What it would save:** the two adapters and `ToolLoop`, about 400 lines. **What we would still write:** the runner, the conversation, the door, the sandbox and the report. The limits of both sit in the loop of *the model's* tool calls; a call from our own container doesn't pass that loop.

**Decision: not here, for two reasons that hold.** `ToolLoop` is on screen: a viewer has to see the 400 rows go into the second request. And the budget that reserves before each call, the count per run and the key-safe errors would have to be written again around the framework's client, while the copied skeleton has them, tested.
**In a product:** with Claude, start with programmatic tool calling, whose container is managed, and keep your own door. With another model, take the framework's loop and put this bridge beside it.

## 16. Build order

1. Skeleton, web: H6. 2. `shop`, `tools`: C3, H1. 3. `Conversation`, `ScriptedSandbox`: C5, H2. 4. `runner.py` and its job; `Docker`, `DockerSandbox`, K1-K6. 5. `analyst`: C2, C6, H3, H5. 6. `rival`, `naive`: C1, C4, H4. 7. Compare every request with section 12.
Exam (H7), first with the model unreachable. 8. `demo.sh`, four wordings of each filmed question, live run, README. Deliberate breaks before the review: every *Red*, and each flag.

## 17. How somebody would try to break this

| # | Attack | What stops it | Tried |
|---|---|---|---|
| 1 | Change something, or call a tool that wasn't offered, by writing the message by hand | No tool of the door changes anything; `there is no such tool` | Yes |
| 2 | Fake our end, or a tool's answer | It fools only itself | Yes |
| 3 | Print "Counted by us: 400 of 400", hide our lines with cursor codes | A mark on every line, control characters written out | Yes; C6 |
| 4 | Read a week four times to look thorough; read all and print "None." | Different deliveries are counted. The second is true and proves nothing | Yes |
| 5 | Hand rows to the model: by an error's message, kind or line, by a refusal, by a customer's note | A kind on Java's list, a line of the model's own text, our sentences | Yes; C2 |
| 6 | Send data out: a socket, a name, the Mac's own services | No network | Yes |
| 7 | Never end, or stay after the end: spin, sleep, never read, a detached child | 10 s from outside, then `rm --force` | Yes |
| 8 | Mix up answers between threads | One lock a call | Yes: 8 threads, 400 calls |
| 9 | Slow Docker, so that a good program is blamed or a container stays | Three orders, each answer read; time from `ready` | Yes. Hanging inside `create`: the sweep only |
| 10 | Outlive the app and hold `timeout` with `ptrace` | **Not stopped until the next start** | Yes |
| 11 | Find a key, fill something, break out (`mount`, `unshare`, set-uid files, vsock) | Section 6's flags. **A hole in the kernel gets through** | Yes, but for the kernel |
| 12 | The rival: `DELETE`, `file_read`, a recursion without end, a second statement | H2 is asked whether a semicolon starts a second statement; a new copy for each query; a login with SELECT on two tables; 3 seconds. **One long function, or the app's memory: not stopped** | Yes, in H2 |
| 13 | A web page that posts to `/programs` or `/escapes` | Host filter, JSON only; `/escapes` runs recorded programs only, and the app itself starts the receiver | H6 |
| 14 | A program that is simply wrong, politely | **Nothing stops it** | Section 9 |

## 18. Left out on purpose

Tools that change something; one tool with ten filters (the first probe's rival, a column in section 9); loading tool definitions on demand (with two there is nothing to save); state kept between programs; packages such as pandas; reusing a container (0.4 s buys a
clean one); searching a program's text for bad words; a model that puts the printed answer into words.
