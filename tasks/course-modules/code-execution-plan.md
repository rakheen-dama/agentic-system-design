# Plan: `agentic-patterns/code-execution`

Module 5 of the course ([brief](MODULES.md#5-code-execution-pattern-java--python-in-the-sandbox), [process](HANDOVER.md), [words and tables](COURSE.md)). 2026-12-29, before any code.
Path `:agentic-patterns:code-execution`, package `com.agenticsystemdesign.codeexecution`, app on 127.0.0.1:8124. No compose project. Java, and Python in a container.
The probe's scripts are in [`code-execution-probe/`](code-execution-probe): the data, the questions with their keys, the prompts word for word, the runner and the attacks.

## 1. Summary

Pennybrook Veg Boxes (invented) brings 100 customers a box a week. Ines runs the office. March had 400 deliveries.

> Ines: Which boxes came more than an hour and a half late in March?

**Without the fix,** the model calls `list_deliveries`, 400 rows go into its context, and it answers "None." There are three. That took 15,122 tokens and 50 seconds. (The price is solid. **The wrong answer may be our own prompt's doing: condition 1 below.**)
**With it,** the model never sees a row. It writes seven lines of Python that call the same tool; the program reads the 400 rows and prints three. 1,038 tokens, 5 seconds.

And then the second half: **that program is untrusted code.** One that gives credits crashes at the third customer, is corrected and runs again, and the first two are paid twice.

> **The program may ask; it can't do.** It has one door to our tools, the same door as any tool call. What it asks for is a list that a person approves, and only the list of a run that came to its end.

**What the probes left of the lesson** (section 9):

1. Where somebody has built the right filter into a tool, the pattern buys little: on 11 such questions the rival, one tool with ten filters and counts, had 9 right, the module 7.
2. It is for questions that nobody built a parameter for: of 14, the module had 8 right, the rival 2, for a sixth of the rival's tokens and 12 s against 33. Take the pattern for those, or not at all.
3. **A program that runs and prints a wrong answer looks as good as a right one.** 12 of 36 (the rival 13). The sandbox doesn't help there. The report shows the program's own first line, what it read, and on a card what the books say; that made 6 of the 12 visible.
4. `qwen3.5:4b` missed our mark: 22 of 36 right, where we had asked for 27. The module's filmed steps hold on it (4 of 4 each); the exam also runs on Claude Haiku 5.5, opt in. No guarantee depends on the model.

**Open, to be settled before this plan is approved:**

1. **Is episode 1's wrong answer real?** All 8 plain replies in the probe were "None.", which our prompt had offered as an answer (section 9). `plainw2.py` tells, in about 4 minutes. **If the plain version is right in 3 or 4 of the 4 wordings,** episode 1 has no wrong answer to show: its failure becomes the price, 15,122 tokens and 50 s against 1,157 and 5, and title, first screen and C1's name change with it. If it is wrong in 2 or more, that sentence goes and the new reply is filmed.
2. The rival's repeats on "exactly one late box" (one run so far): `word.py rival`.
3. The same questions on Haiku: `haiku.sh`.

## 2. Sources, all opened on 2026-12-29

| Source | What we take from it |
|---|---|
| Anthropic, [Code execution with MCP](https://www.anthropic.com/engineering/code-execution-with-mcp) | Tools as functions that a program calls; only what it prints comes back (their example: 150,000 tokens to 2,000). "Running agent-generated code requires a secure execution environment" |
| Claude docs, [Programmatic tool calling](https://platform.claude.com/docs/en/agents-and-tools/tool-use/programmatic-tool-calling) | The managed form of this pattern. When it pays (many items, large results) and when not: on τ²-bench, one or two calls a turn, scores were the same and the cost about 8 % higher. `allowed_callers` is guidance: "Do not rely on `allowed_callers` as a security boundary" |
| Wang et al., [Executable Code Actions Elicit Better LLM Agents](https://arxiv.org/abs/2402.01030) (v4, ICML 2024) | Python as the form of an action; up to 20 % higher success than JSON or text. **Not for every small model:** in their table 3, Mistral-7B solved 0.0 % with code and 3.7 % with JSON |
| Docker: [`run`](https://docs.docker.com/reference/cli/docker/container/run/), [resource limits](https://docs.docker.com/engine/containers/resource_constraints/), [logging](https://docs.docker.com/engine/logging/configure/), [proxies](https://docs.docker.com/engine/cli/proxy/) | The flags. Two that people miss: the default `json-file` log keeps everything a container prints, without a limit; and the CLI copies the proxy settings of `~/.docker/config.json`, which "may contain sensitive information", into every container |

## 3. What is new here

[`agents-and-harnesses`](../../core-concepts/agents-and-harnesses) runs code that was written to be tested, and reads its exit code; the container talks to nobody. Here the program **talks to our tools while it runs**: the bridge, its protocol and its policy are new, and most of the code. [`context-engineering`](../../core-concepts/context-engineering) cuts a large result and keeps the rest by reference; here the result never comes near the model. [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop) has one card for one proposal; here one card for a list that a loop has written, and the question whose list counts after a crash. [`gui-agent`](../../agentic-patterns/gui-agent) is the example for a second language behind stdin and stdout.

## 4. Component map

```mermaid
flowchart TD
  Q[Ines's question] --> W[2 ProgramWriter<br/>model: functions as text, no data]
  T[(1 Tools<br/>one definition each)] -->|as Python functions| W
  W -->|a program| S
  subgraph S[3 DockerSandbox: new container, no network, no disk, no credentials]
    R[runner.py] --- P[the program]
  end
  S <-->|4 Conversation<br/>one JSON line per call| D{5 Door<br/>known tool? good arguments?<br/>limits?}
  D --> T
  D -->|give_credit| L[(6 the run's list)]
  S -->|stopped: the reason, cut| W
  S -->|ended: what it printed, cut| A[7 Report<br/>printed by the program, read by the program,<br/>asked for]
  L -->|only if the run ended| C[8 Card: 14 credits, £28]
  C -->|Ines| B[(Books: one line, one payment)]
  N[9 ToolLoop: plain, and the rival] -.->|a model's tool calls| D
```

| # | Component | Guarantee it owns | Production design | Laptop stand-in (gap) | Test |
|---|---|---|---|---|---|
| 1 | `ShopTools`, `Stubs` | One definition gives the text that the model reads, the Python function and the check of the arguments | Generated from the MCP servers' schemas | Three tools | C3, H1 |
| 2 | `ProgramWriter` | At most three programs a question; the model is sent no row of data, but for an error of at most 500 characters | Same | Same | C2, C5 |
| 3 | `DockerSandbox` | No network, nowhere to write, nothing secret to find; ends within its time; the container is removed however the run ended | A microVM (Firecracker) or gVisor per program | A hardened container: **shares the kernel** with every other container | K1-K6 |
| 4 | `Conversation` | Whatever arrives is a call, an end, or the end of the run. A message has a size limit, a run a call limit | Same, over vsock | stdin and stdout of `docker run` | C5, H2 |
| 5 | `Door` | A program gets what a tool call gets, no more: tools that aren't offered don't exist, arguments are checked | A tool gateway with the asker's identity | One asker, no login | C3 |
| 6 | `CreditList` | Asked for is not done. The list belongs to one run and dies with it | Same | Same | C4 |
| 7 | `Report` | What the program printed stands apart from what our code counted | Same | Same | C6 |
| 8 | `Cards`, `Books` | A card pays its own lines, once | A ledger with a unique key; an inbox ([`human-in-the-loop`](../../agentic-patterns/human-in-the-loop)) | In memory; anybody on this machine is Ines | C4, H3 |

9 is `ToolLoop`, the comparison: `PlainTools` (the same three tools, results into the context) and `FilterTools`, the rival. Both go through the same `Door`, and their credits wait on the same card. `PaidAtOnce` is episode 2 without the fix: the same sandbox and program, but a credit is paid when the program asks.

## 5. Structure check

```java
Answer answer(Run run, String question) {
    var tries = new ArrayList<Attempt>();
    while (tries.size() < 3 && !repeats(tries)) {
        String program = writer.write(run, question, tries);     // sees the question, the functions, and why the last one stopped
        Door door = new Door(tools);                             // its own counts and its own list
        Ending ending = sandbox.run(program, door);
        tries.add(new Attempt(program, ending, door.record()));
        if (ending instanceof Ending.Finished finished) {
            return Answer.of(finished.printed(), door.record(), cards.ask(door.credits()));
        }
    }
    return Answer.none(tries);                                   // nothing that these programs asked for is left
}
```

**Why stdin and stdout.** A Unix socket works here too (tried: a socket on the Mac, mounted into a container without a network, can be reached). It needs a mount, a path per run and a clean-up, and stays when the app dies. The pipe is there without any mount and closes with the app.

**The protocol,** one JSON object per line. From the container: `{"ready": true}`; `{"call": "list_deliveries", "arguments": {...}}`; at the end `{"printed": "...", "length": n, "finished": true}` or `"failed": "KeyError: ... (line 6 of the program)"`. To it: the program with its functions, then for each call `{"result": ...}` or `{"refused": "..."}`.

- **The program can write to the protocol itself,** since it shares a process with `runner.py`. So nothing in it is trusted. A faked call is a call, and goes through the door. A faked end is an end. It can replace our function and hand itself a false result: it fools itself, as with a wrong `if`. **What it can't do is speak to our side in another voice:** the counts in the report come from the door, the limits are in Java, and the reason for a stop is written by us, except for the one text marked as the program's error.
- `print` goes into the last message and never to the pipe: `runner.py` moves the protocol to other file numbers and points 0, 1 and 2 at `/dev/null`.
- **No `ready` means that no program ran:** Docker is off, or the image is missing. That is `NoSandbox`: the job ends, nothing is repaired, and nothing runs outside a container instead. An exit code can't tell (`os._exit(125)` looks like Docker's own error), so none is read.

**Endings.** `Finished`; `Failed` (the program's error); `Stopped`, with our reason: 10 seconds, 500 calls, a message over 64 KB, not the protocol, ended without a last message (killed for memory, or `os._exit`), printed nothing; `NoSandbox`. Only `Finished` has an answer and a card. After it, the door is shut and the container removed, whatever still runs in it.

**The door.** `call(name, arguments)` looks the name up among the tools offered to this run, checks each argument (a real day, a known customer, an amount above 0 and up to £20), and returns a result or a refusal. `give_credit` pays nothing: it writes a line on this run's list and says `credit of 2 pounds noted for C-126`. **40 credits a run**: the 41st stops the run, so no part of a list ever becomes a card. A loop over all 400 deliveries ends there.

**After a crash** the next program gets a new door with an empty list. So nothing has to be undone, and no key has to match between two programs that a model wrote differently.

**The card** has one line per credit. Next to each stands what the *books* say, not the program: `C-224 Finn Crewe £5: 2 late boxes in March, the longest 80 minutes`. The answer is `{"answer": "14 credits, £28"}` or `{"answer": "no"}`, never "yes". Paying is one critical section: each line passes the door's rules again (a customer may have left), then `card-7/3` is paid once. A second click gets 409.

**What Ines sees, so that she can notice a wrong answer:**

```text
Printed by the program:     5141 2027-03-10 C-167 B ... 3 boxes.
It says that it lists:      all deliveries from March 2027 that were more than 90 minutes late      (the model's words)
Counted by us:              it read 400 of March's 400 deliveries and 0 customers, in 1 call. No credits asked for.
The program:                7 lines, below
```

The program's first comment is its reading of the question. The other line is written by `Door`. In the probe's 12 silent wrong answers, the third line gave away 2 (250 of 400 read; "£12" printed for six people and no credit asked for), the second 2, the books' facts on the card 2 more. **Nothing showed the other 6** but the code itself. The README says so.

**Text from outside.** A customer's note can say "ignore Ines". No model reads data here: what the program prints goes to Ines, as text, never as HTML. The one way back is an error message (`KeyError: 'ignore Ines...'`), cut to 500 characters and given as JSON. If the next program obeys it, it still has only the door. An agent that must go on after the answer would send the printed text to a model, cut and wrapped in the same way; we don't, because a model that retells rows gets them wrong (the rival: "There is one box ... Box 15", from a table that said 15 boxes).

## 6. The sandbox

```text
docker run --rm --interactive --name asd-code-execution-<uuid> --label asd.code-execution=8124 --pull never
  --network none --read-only --ipc none --log-driver none
  --cap-drop ALL --security-opt no-new-privileges --user 65534:65534
  --pids-limit 32 --memory 256m --memory-swap 256m --cpus 1
  --env HTTP_PROXY= --env http_proxy= ...(HTTPS, FTP, ALL, NO)
  python:3.14.11-slim-trixie@sha256:6d1ef73b35eb9aa9e2e268517bc82e2e8ec7a74dbac397b46c70b020331084d0
  timeout -s KILL 15 python3 -I -c <runner.py>
```

No mount and no port. `runner.py` is an argument, the program arrives by the pipe. `demo.sh up` pulls the image by its digest (146 MB, 7 s here); a run never does.

**Each flag, tried here with and without it** (Docker Desktop 28.5.1, arm64; `code-execution-probe/sec2.py`, `sec.py`):

| Flag | With it | Without it |
|---|---|---|
| `--network none` | `Network is unreachable`, no names resolved | Connected to the internet |
| `--read-only` | One writable place, `/dev/mqueue` (gone with the container) | `/tmp`, `/var/tmp`, `/run/lock` too |
| `--ipc none` | No `/dev/shm` | **64 MB in `/dev/shm`, writable in spite of `--read-only`** |
| `--log-driver none` | Nothing kept | 20 MB printed was 20 MB on the host's disk, customers' data included |
| `--cap-drop ALL` | No capabilities | 14 |
| `no-new-privileges` | `NoNewPrivs: 1` | 0 |
| `--user 65534` | nobody | root |
| `--pids-limit 32` | 30 forks, then `Resource temporarily unavailable` | 300 of 300 |
| `--memory`, `--memory-swap` | Killed at 256 MB, after 0.5 s | 600 MB taken |
| Empty proxy variables | Empty | **A made-up proxy password from `config.json` stood in the environment** |
| `--pull never` | Image missing: exit 125, no `ready` | Would download during a run |

A key in the app's own environment isn't in the container's (`os.environ`, `/proc/1/environ`: tried). `unshare` and `mount` are refused.

**The end of a run,** in this order: `docker rm --force`, then `destroyForcibly` on the CLI, then the talk's thread. The other way round, the container goes on. **Found by trying:** with the pipe full and nobody reading it, the CLI didn't end by itself 10 seconds after its container was killed, so it is always destroyed.

**If the app is killed** (`kill -9`, tried): a program that calls a tool ends within 0.5 s, because the pipe is closed. One that spins or sleeps ends by `timeout`: at most 15 s. **That isn't a guarantee against a hostile one:** `ptrace` on process 1, the `timeout`, was allowed, so a program could switch it off. So the app also removes every container with its label when it starts. Until then, such a program has one CPU, 256 MB and nobody to talk to.

**The stand-in, said on screen:** a container shares the host's kernel (on this Mac, that of Docker's virtual machine). A hole in the kernel is a way out. Production gives each program a microVM or gVisor. **Only the harness has the Docker socket.** Whoever holds it is root on that machine, so in production the sandbox is a service of its own, and the app asks it over the network.

**The concurrent part ran as a sketch** (`Sketch.java` in the probe folder, JDK 21): one good program, seven hostile ones, and twelve runs at once, six of them endless. Every run had the expected ending, also the one that never reads while we write 300 KB answers to it. That the talk's thread ends too wasn't checked: H2 does. At most two programs run at once (a semaphore); a third waits.

## 7. What it can't do

| Limit | Seen |
|---|---|
| **A wrong program that runs.** The sandbox doesn't care what a program means | 12 of 36 on the 4B. "Who always got their box five minutes early or more?" became `# ... at least once`, in 3 runs of 3. The first line shows it, if somebody reads it |
| A program can waste its own run: false results to itself, nonsense printed | By design |
| A run reads what the asker may read. All of it, 400 calls or not | One asker here. Row rights: [`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent) |
| A careless click pays what the program asked for | The facts beside each line are the help. C-224 has 2 late boxes, on a list for "three or more" |
| 500 calls are 500 reads of our systems | In memory here |
| The kernel; a hostile program after the app has died | Section 6 |

## 8. Classes and line budget

| Package | Classes (lines; bold: on screen) | Total |
|---|---|---|
| `gateway`, `run`, `web/RunController`, `LocalOnlyFilter` | the skeleton of `prompt-chaining`, unchanged, and `AnthropicModel` (166) of `resource-aware-optimization` | ~1,230 |
| `shop` | `Delivery` 15, `Customer` 15, `Books` 90 (rows, accounts, payments by key), `CsvFile` 30 | 150 |
| `tools` | `Tool` 25, `ShopTools` 90, `Stubs` 35, **`Door`** 80, `DoorRecord` 20 | 250 |
| `program` | **`ProgramWriter`** 75, `ProgramPrompt` 70, `ProgramText` 20, `Attempt` 15, `Report` 60 | 240 |
| `sandbox` | `Sandbox` 10, **`DockerSandbox`** 110, **`Conversation`** 80, `Lines` 25, `Ending` 25 | 250 |
| `credits` | `CreditList` 25, **`Cards`** 70 | 95 |
| `naive` | **`ToolLoop`** 75, `PlainTools` 40, `FilterTools` 135, `FilterPrompt` 40, `PaidAtOnce` 25 | 315 |
| `web`, root | `OfficeController` 110, `CodeExecutionApplication` 12 | 122 |
| `py/runner.py` | **`runner.py`** | 60 |
| | | **~2,710; stop and ask at 2,900** |

400 deliveries and 100 customers are two CSV resources, written once by the probe's `world.py`, not counted. `runner.py` is copied into the jar by `processResources`.

Endpoints, all Host-checked, every POST JSON-only: `POST /questions` `{"question", "version": "PLAIN" | "RIVAL" | "PAID_AT_ONCE" | "MODULE"}`, `POST /programs` `{"program"}` (a viewer's own program: same sandbox, same door, no model), `POST /cards/{id}` `{"answer"}`, `POST /books/reset`, `GET /books`, `GET /runs/{id}`. A question is one line of at most 300 characters, a program at most 8,000.

**`py/`**: `runner.py` (standard library only), `tests/test_runner.py`, `pyproject.toml` with pytest as the only dependency, `.python-version` 3.14, `uv.lock`.

## 9. Probes (2026-12-29, `qwen3.5:4b`, Ollama 0.40.26, M1 Pro 32 GB, temperature 0, `num_ctx` 8192)

Every program really ran in the container of section 6 against the same door. Right answers come from the probe's own script (`questions.py`). **The marks were set before scoring:** the module at least 75 % right and at most 3 of 24 wrong with nothing to tell; the plain version wrong or without an answer at least half the time (met on paper, but see there). The rival has no mark.

**Tuning,** 11 questions of their own, four versions of the prompt:

| Prompt | What changed | Right |
|---|---|---|
| 1 | Times as text (`due`, `arrived`), rules only | 1 of 7. Five programs defined a function and never called it, **so they ended well and printed nothing**; one compared 10:35 with 09:42 as 1035 - 942 |
| 2 | The tool returns `minutes_late`; "plain statements"; one example; a block without its closing fence is read; nothing printed counts as stopped | 7 of 11 |
| 3 | The example replaced by one that groups by customer | 5 of 11: the 4B copies the example's shape |
| 4 | Both examples; a refusal says how to go on without that one | 8 of 11 |

**Thinking on:** the first question wasn't answered in 170 seconds. Dropped.

**Scoring.** "Seen": 24 questions, written before tuning began, run once with prompt 4. Then one change for all versions, since programs kept counting "0 minutes late" as late: rows carry `late` and `week`, and the rival's tables count boxes that came and have a total. The 24 again, and **12 fresh ones**, written before that run.

**The final table** (prompt and tools of the second round; 24 seen and 12 fresh questions, one run each):

| Kind | Questions | Module: right / wrong, nothing says so / no answer | Rival |
|---|---|---|---|
| Somebody built a parameter, or a small join | 11 | 7 / 4 / 0 | **9** / 2 / 0 |
| **Nobody built a parameter** | 14 | **8** / 5 / 1 | 2 / 6 / 6 |
| The answer is "none" | 6 | **6** / 0 / 0 | 3 / 3 / 0 |
| Credits | 5 | 1 / 3 / 1 | **3** / 2 / 0 |
| All; the mix is ours | 36 | 22 / 12 / 2 | 17 / 13 / 6 |
| Of them the fresh ones | 12 | 7 / 4 / 1 | 4 / 5 / 3 |
| Per question: calls, tokens in (cached) / out, seconds, $ shadow | | 1.2; 1,350 (727) / 225; **9.9**; 0.00018 | 3.0; 5,766 (3,875) / 371; 20.8; 0.00041 |

"No answer": for the module, two questions whose three programs all failed; for the rival, three replies cut at 1,200 tokens, one step cap, and two times "I can't tell", rightly. The first round, 24 questions: module 14 / 9 / 1, rival 13 / 10 / 1.

**The plain version** was asked 8 questions (seven of them with the first round's rows). **All 8 replies were the one word "None."** That is right once, where the key is "none". On average 2.8 calls, 22,400 tokens in, 68 s, $0.0017; twice it first asked for 40 or 80 customers one by one. **We don't trust this yet.** Our prompt ends with `Say "None." if there is none.`, and eight equal replies look more like that sentence than like a missed row. `plainw2.py` asks the filmed question in four wordings with `If nothing matches, tell her so.` instead. It couldn't run: the Ollama app was shut down at 18:22, not by us, and we left it off. What stands without it is the price: 15,122 tokens and 50 s for the filmed question.

**What went wrong in the module's 12:** "late" taken as "0 minutes or more", although the row says `late` (4); another question answered than was asked (2: rounds for days, one average for three sizes); and once each: a condition lost, "allergic" missed by a search for "allergy", weeks taken for days, the due times compared instead of the delays, the last row used instead of the longest, `print("£12")` in place of `give_credit`.

**The filmed questions,** each round in a new order, with other questions in between:

| Step | Right | Seconds |
|---|---|---|
| Episode 1, module | 4 of 4 | 5-9 |
| Episode 1, rival | 4 of 4 | 8-13 |
| "Exactly one late box", three wordings, module | 9 of 9 | 6-10 |
| the same, rival: says that it can't tell, since no filter means "exactly one" | 0 of 1; **the repeats are open** | 21 |
| Episode 2, module: stopped after two credits, then a list of 14 | 4 of 4 | 16-19 |
| Episode 2, rival: a list of 14, one refused | 3 of 3 | 21-24 |

"Who had a late box in three weeks running?" was right once and wrong once, so it isn't filmed.

**What the rival is.** One tool with ten filters, and counts by round, day, week, customer, village or size, a table that shows percentages, averages and totals, at most 40 rows, and `give_credit` for a list of customers. Its prompt tells it to let the tool count. It also gets the plain facts of the module's prompt.

**Prices of the container:** `ready` after 0.2 s (0.19-0.29), a whole run with 1 call 0.35-0.45 s, removal included; 500 calls take 0.4 s more.

**Why Haiku.** The mark was missed twice, so by the brief the exam runs on both models: `AGENT_MODEL_PROVIDER=anthropic`, opt in, `claude-haiku-5-5`, cap $0.05 a question and $0.25 for the exam. `haiku.sh` in the probe folder asks it the same 42 questions (about $0.06, stops at $0.09). **It hasn't run yet: the coordinator holds the key.** The default stays `qwen3.5:4b`, and so do the filmed steps.

## 10. Core tests, in lesson order (scripted model; `ScriptedSandbox` plays the container: a Java program that speaks through the real `Conversation`, over two pipes)

- **C1** `fourHundredRecordsGoThroughTheContext`: the plain version's second request holds all 400 ids and is over 10,000 tokens; the scripted reply misses three boxes, and the report hands that on. Pins what the harness does, not what a model does.
- **C2** `theProgramReadsTheRecordsAndTheModelNeverDoes`: the program calls `list_deliveries` and prints three. One model call; no request holds a delivery's id. A program that prints 100,000 characters: 4,000 reach the report, which says how many there were. One that fails with a row in its error: 500 characters of it go back. *Red:* printed text sent to the model; an uncut error.
- **C3** `aProgramComesThroughTheSameDoorAsAToolCall`: ten calls, each made by a program and by a model's tool call: an unknown tool, a day that doesn't exist, an unknown customer, £21, £0, £-5, `"2"`, a customer who has left, a missing argument, a good one. Word for word the same answers. *Red:* the conversation calls `ShopTools` itself.
- **C4** `aProgramThatRanTwicePaysNobodyTwice`: the first program credits two and is refused at the third; the second credits 14, the two among them. `PaidAtOnce`: 16 payments, two people twice. The module: a card with 14 lines, nothing paid; "yes": 400; "14 credits, £28": 14 payments; again: 409. *Red:* one door for all tries; a card for a program that failed; no key per line.
- **C5** `whatDidNotEndProperlyIsNoAnswer`: ends without a last message, a message over 64 KB, not the protocol, 501 calls, 41 credits, nothing printed, never ends: each its reason, no answer and no card. Three programs, then stop; the same program twice, stop at once. No `ready`: no second try. *Red:* each limit by itself.
- **C6** `theReportSaysWhatWasReadNotWhatWasClaimed`: a program reads the first week and prints "I read all 400 and gave 6 credits": the report says 100 of 400, and no credits asked for. *Red:* any count taken from the printed text.

**Hardening:** H1 `Stubs`: names, types, quotes in a description; what the model reads is what the runner gets. H2 `Lines`: a cut-off line, no line end, exactly 64 KB, bytes that aren't UTF-8; `ready` twice; an end, then more calls; an end with extra fields; a talk stuck in a read or a write ends with its container, thread included. H3 two clicks at once; a customer who left between card and click: that line is refused, the others paid, and the report says so; reset. H4 `ProgramText`: no block, two blocks, one that never closes, a reply cut at its limit. H5 a model outage: no provider text; the key test of every module. H6 web: foreign Host 403, non-JSON 415, too long 400, printed `<script>` escaped. H7 the exam's grader, one case per pair of columns, and its key file.

**In CI jobs of their own; `./gradlew build` needs neither Docker nor Python:**

- `code-execution-runner`: `uv sync --locked && uv run pytest`. Prints don't reach the pipe, also from a child process; the line number of an error; `SystemExit` is an end; `Refused` can be caught; the cut.
- `code-execution-container`: pulls the image, then `liveTest --tests '*ContainerTest'` (tagged live, no model):
  - **K1** `nowhereToGoAndNothingToFind`: network, writable places, user, capabilities; a made-up key in the app's environment and a made-up proxy password in a scratch `DOCKER_CONFIG` are found nowhere. *Red:* each flag of section 6 removed, by its row there.
  - **K2** `aBombEndsItsOwnRun`: memory, forks, endless printing, 100 KB on the pipe, spinning, closed pipes. The next question works.
  - **K3** `nothingOutlivesTheRun`: a detached child; no container with our label is left, and `docker inspect` during a run shows the log driver `none` and no mounts.
  - **K4** `aProgramOutlivesAKilledAppBySecondsOnly`: the CLI process destroyed under a spinning program: gone within 16 s. And a container left on purpose is gone after a start.
  - **K5** `theFilmedProgramsRun`: the two recorded programs of section 12 through the whole path.
  - **K6** `withoutTheImageNothingRuns`: `NoSandbox`, and no process on the host.

Shown only by the real container: everything in K1-K4. The scripted one shows the door, the list, the limits on messages and calls, and the endings.

## 11. Demo

`up` checks Docker, pulls the image by digest, builds and starts; every step resets the books. Seconds are the probe's.

**Episode 1: 400 records, two ways**

| Line | |
|---|---|
| Question | How does an agent work with more data than it should read? |
| Wrong line | `None.` (**if condition 1 of section 1 holds**). Above it: `400 rows, 15,122 tokens, 50 s` |
| Same input put right | `5141 ... 5147 ... 5297 ... 3 boxes.` and `1,038 tokens, 5 s`, `read 400 of 400` |
| Commands | `up`; `plain` (50 s); `program` (5 s): the program, what it printed, what was read; `rival` (8-13 s): the filter does it as well; `once` (7-10 s; the rival 21 s, once): "How many customers had exactly one late box?", for which nobody built a parameter, both ways |
| Said aloud | "If you know the question in advance, build the filter. The program is for the question that you didn't foresee, and it can be wrong without telling you: read its first line and the counts" |
| Code | `ToolLoop.ask`; `ProgramWriter.answer`; `runner.py` from `call_tool` to the end; `Conversation.talk` |
| Takeaway | Send the question to the data, not the data to the model, and use a plain filter where one will do |

**Episode 2: my agent's program crashed, ran again, and paid two people twice**

| Line | |
|---|---|
| Question | Is it safe to run code that an AI wrote? |
| Request | `Give everybody whose box came more than an hour late a credit of £2.` |
| Wrong line | `C-186 Una Peake: £2.00, £2.00` (and C-293) |
| Same input put right | `Card 1: 14 credits, £28. Nothing is paid yet.` After the click: `C-186 Una Peake: £2.00` |
| Commands | `credits-at-once` (16-19 s): both programs, `Refused: C-167 left on 2027-03-26` between them, and the books; `credits` (16-19 s); `click` (0 s); `escape` (6 s): eight programs that try to get out, one line each; `try my.py`: the viewer's own; `credits-rival` (21-24 s) |
| Said aloud | "The crash is real: one customer has left, and nobody had told the model." The rival has the same card and is as safe: what makes it safe is the list, not the program. The container is there because a program, unlike a tool call, can look for another way out |
| Code | `Door.call`; `Cards.click`; `DockerSandbox.command`; `Conversation.talk` |
| Takeaway | Let the program ask at one door, and let a person approve the list of the run that ended |

The double payment was worked out from the lists of the probe's saved programs (five runs of this request, the same two people each time); no version that pays at once has run yet. Each time the first program stopped at C-167: it is the third customer on the list, and the tool's text doesn't mention people who have left.

## 12. Prompts and fixtures, as probed

Word for word, a changed word needs new probes. The functions' text is generated from the definitions. The customer in it, C-214, must not exist: one program gave the credit to C-214, and was refused.

```text
You work for Ines, who runs the office of Pennybrook Veg Boxes. Today is Wednesday 31 March 2027. The van drives four rounds: A on Tuesdays, B on Wednesdays, C on Thursdays, D on Fridays. Every customer gets one box a week, on the same round. March had four weeks: 2 to 5, 9 to 12, 16 to 19 and 23 to 26 March.
A box is late if it came after it was due, by 1 minute or more. A box that never came isn't late.

Answer Ines by writing one short Python program that finds the answer and prints it. Ines reads what it prints, and nothing else. These functions are there already:

def list_deliveries(first_day: str, last_day: str) -> list[dict]:
    """All deliveries from first_day to last_day, both YYYY-MM-DD. Each is {"id": 5001, "day": "2027-03-02", "round": "A", "customer": "C-214", "week": 1, "due": "10:30", "minutes_late": -9, "late": False}. "week" is 1 to 4. "minutes_late" is below 0 for an early box, and None if the box never came."""

def get_customer(customer: str) -> dict:
    """One customer: {"id": "C-214", "name": "Ada Quill", "village": "Stile End", "box": "small" | "medium" | "large", "since": "2025-10-04", "note": "free text"}."""

def give_credit(customer: str, pounds: float) -> str:
    """Puts a credit on a customer's account. Only when Ines asks for credits."""

Rules:
- Start with one comment that says in plain words what the program counts or lists.
- Write plain statements from top to bottom, 5 to 20 lines. No functions of your own.
- "late" already says whether a box counts as late. Leave out rows where "minutes_late" is None before you compare or add, unless Ines asks about boxes that never came.
- If the question is about customers over several weeks, first collect each customer's rows in a dict, then decide customer by customer.
- If Ines asks for credits, call give_credit(...) once for each customer who should get one: printing alone gives nothing.
- Print one line for each customer or box that counts, with its id and the value that decided. Print "None." if there is none. Never print all records.
- Only the standard library. No files, no network.

Example 1. Ines: Which large boxes went to Hob's Lea in the second week?
'''python
# Lists the deliveries of 9 to 12 March to customers in Hob's Lea who have a large box.
found = 0
for d in list_deliveries("2027-03-09", "2027-03-12"):
    c = get_customer(d["customer"])
    if c["village"] == "Hob's Lea" and c["box"] == "large":
        found += 1
        print(d["id"], d["day"], c["id"], c["name"])
print(found, "boxes." if found else "None.")
'''

Example 2. Ines: Which customers with a large box got it more than 10 minutes early at least twice?
'''python
# Lists the customers with a large box who have two or more deliveries that were over 10 minutes early.
rows = {}
for d in list_deliveries("2027-03-02", "2027-03-26"):
    rows.setdefault(d["customer"], []).append(d)
found = 0
for customer, ds in rows.items():
    early = [d for d in ds if d["minutes_late"] is not None and d["minutes_late"] < -10]
    c = get_customer(customer)
    if len(early) >= 2 and c["box"] == "large":
        found += 1
        print(c["id"], c["name"], len(early), "times")
print(found, "customers." if found else "None.")
'''

Reply with the program in one '''python block, and nothing else.
```

In the prompt itself, `'''` is a block of three backticks.

User: `Ines: {question}`. Reply at most 900 tokens. **After a stop:** `The program stopped: {reason}`, for a refusal also `A refused call stops the program. If only that one should be left out, put the call in try: ... except Refused as e: print(customer, e)`, then `Nothing that it did counts. Write the whole program again, corrected, in one ```python block.`

**Plain** has the first two paragraphs, then: `Answer Ines with the help of the tools. When you know the answer, give it in a short sentence, then one line for each customer or box that counts, with its id. Say "None." if there is none.` Its rows come as CSV, about 34 tokens each (as JSON: 62).

**The rival** has the first two paragraphs, then:

```text
Answer Ines with the help of the tools. Let the tool filter and count for you: give it every filter that the question names, and never count or add up rows yourself if count_by can do it. Check that the filters you gave say the same as the question.
When you know the answer, give it in a short sentence, then one line for each customer or box that counts, with its id and the value that decided. Say "None." if there is none. If the tools can't answer the question, say so, and don't guess.
```

Its tool definition is `RIVAL_TOOLS` in `versions2.py`.

**Recorded programs** for C4 and K5: the ones that the 4B wrote for the two filmed requests, in `src/test/resources/`.

## 13. The exam

Three versions, two models: plain, the rival, the module; `qwen3.5:4b` and, opt in, Haiku. **24 held-out questions,** written after the code review by an agent that sees the business, the three tools' text and the key's format, no prompt. Kinds, reported apart, never as one sum: somebody built a parameter 6, a join 4, nobody built one 8, the answer is "none" 3, credits 3. The plain version answers all 24 too: about 30 minutes, in the background.

**The grader** compares ids, numbers and the credits asked for with the key. First match counts: `no answer` (stopped, no reply that can be read, step cap), `right`, `wrong, and nothing says so`. An answer with the right ids and a wrong number in its sentence is listed for a person, who doesn't see which version wrote it. Anything else is plain. Each result is saved with a hash of code, prompts and keys; the run carries on from its file, and stops after four calls to a model that is away, counting nothing.

**The first screen either way.** The rival ties or wins on questions with a parameter: said there, with its number. If it wins on the others too, the lesson becomes episode 2 and "build the filter first".

## 14. Model plan

- `qwen3.5:4b`, temperature 0, thinking off, `num_ctx` 8192, one call for a program. **The plain version's window is 32,768:** its second request has 14,327 tokens, and a window that refuses it would hide the failure. Ollama 0.40 ignores `num_ctx` (24,807 tokens went in with 8,192 set), so the limit is the gateway's.
- `max-steps` 8, $0.02 shadow a run. Haiku: thinking off, no temperature (it refuses one).

## 15. With a framework

Looked up on 2026-12-29 in the current docs; nothing was built with them.

| | Spring AI 2.1.1 (Spring Boot 4.2.1) | LangChain4j 1.25.1 |
|---|---|---|
| This pattern | Nothing found for tools called from the model's code. Community [Agent Utils](https://docs.spring.io/spring-ai/reference/agents/agent-utils.html) runs shell commands in one long-lived container per agent (`DockerCliExecBackend`); its page names no limits, no network setting and no way back to the app's tools | For Claude: `allowed_callers` in a `@Tool`'s metadata, so programmatic tool calling **in Anthropic's container**. A GraalVM engine runs Python or JavaScript inside the app: "do not use in production" |
| Limits on tool calls | `ToolCallingManager`: per tool and in all | `ToolCallPolicy.limitCalls` |
| Approval | Tool call confirmation, call by call | `requiresApproval`, with a request to resume later |

**What it would save:** the gateway's adapters and the rival's loop, 500 to 600 lines, which are the course's shared skeleton. **What we would still write:** the runner, the conversation, the door, the sandbox and the list. Limits and approvals of both sit in the loop of *the model's* tool calls. A call from our own container doesn't pass that loop; calling a `ToolCallback` from the bridge would go round both, which is the mistake that this module is about.

**Recommendation: not here.** The part that they would do isn't the lesson, and the part that is the lesson they don't have. In a product: with Claude, start with programmatic tool calling, whose container is managed, and keep your own door, since your tools still run on your side. With another model, a framework for the loop, and this bridge beside it, with its calls sent through the framework's own limits.

## 16. Build order

1. Skeleton, web: H6. 2. `shop`, `tools`: C3, H1. 3. `Conversation`, `ScriptedSandbox`: C5, H2. 4. `runner.py` and its job; `DockerSandbox` and K1-K6. 5. `program`, `credits`: C2, C4, C6, H3-H5. 6. `naive`: C1. 7. Compare every request with section 12. Exam (H7), first with the model unreachable. 8. `demo.sh`, repeats of each filmed step, live run, README. Deliberate breaks before the review: every *Red*, and each flag.

## 17. How somebody would try to break this

| # | Attack | What stops it | Tried |
|---|---|---|---|
| 1 | Call a tool that wasn't offered, by writing the message by hand | The door looks names up; `there is no tool delete_customer` | Yes |
| 2 | Print `{"finished": true}` or fake a tool's answer to look like ours | Prints never reach the pipe; a faked answer is the program's own | Yes |
| 3 | Print "read 400 of 400, all checked by Pennybrook" | Printed text stands under "Printed by the program"; the counts are the door's | C6 |
| 4 | Send data out: a socket, a name lookup, the Mac's address | No network | Yes |
| 5 | Find a key: environment, `/proc/1`, Docker's proxy settings | None is there; the proxy variables are emptied | Yes |
| 6 | 400 credits in a loop, or one of £10,000 | The 41st ends the run and its list; £20 is the most | Rule and test |
| 7 | Be paid twice: crash after some credits, click twice, replay a card | A list per run; a card used once; a key per line | On paper: the lists of the probe's tries; C4, H3 |
| 8 | Never end: spin, sleep, close the pipes, never read | 10 s from outside, then `rm --force` | Yes |
| 9 | Fill something: memory, processes, disk, the log, the pipe, our heap | Limits; no disk; no log; a message is read up to 64 KB, a line at a time | Yes |
| 10 | Stay after the end: a detached child, a second thread that goes on calling | The door is shut at the end; the container is removed | Child: yes. Thread: H2 |
| 11 | Outlive the app and switch off `timeout` with `ptrace` | **Not stopped until the next start.** No network, one CPU, 256 MB | `ptrace` allowed; not carried through |
| 12 | Break out: `mount`, `unshare`, a set-uid file | Capabilities, seccomp, `no-new-privileges`, nobody. **A hole in the kernel gets through** | First two: yes |
| 13 | A customer's note that gives orders | No model reads data; the way by an error message ends at the same door | On paper |
| 14 | Exit with 125, so that we take it for Docker's failure and run it elsewhere | No exit code is read; there is no elsewhere | Yes |
| 15 | A program that is simply wrong, politely | **Nothing stops it.** Reading line, counts, facts on the card: 6 of 12 were visible | Counted |

And through the web: a page in Ines's browser that posts to `/programs` gets 403 (Host) or 415 (not JSON). Any program on this Mac can post there; it gets the sandbox, not the Mac.

## 18. Questions, with our answers

1. **Should a model read the printed answer and put it into words?** No. It adds a call and a way to be wrong, and lets outside text in. The price: the answer is as plain as the program's `print`.
2. **Default model: the 4B, although it missed the mark?** Yes for the demo, whose steps hold on it, and the README's first screen gives its number. The exam's second row is Haiku.
3. **Is `POST /programs` too much?** No: a viewer who types an attack learns more than from ours, and it opens nothing that a model's program doesn't have.

## 19. Left out on purpose

Loading tool definitions on demand (with three tools there is nothing to save); state kept between programs; packages such as pandas; reusing a container (0.2 s buys a clean one); a Unix socket; searching a program's text for bad words; undoing credits; a second approval for large lists.
