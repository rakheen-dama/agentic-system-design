# Code execution: send the question to the data

Ines runs the office of a veg box round (invented). The van company's app has March's 400 deliveries. She asks: *"Which boxes on round B were
over forty minutes late in March?"* Her assistant loads the rows into its context, all of round B's among them, and lists eight, one of
them wrong. **There are nine.**

> **Send the question to the data, not the data to the model.**

Here the model writes some Python, which runs in a sandbox, calls the van's app and prints the nine. The model never sees a row.

Of 24 unseen questions, loading the rows got 11 right with Claude Haiku 5.5, and 5 with a small local `qwen3.5:4b`. Programs got 24 and 10.
**One SQL query got 22 and 10. If one database has your data, write the query.** A program is for data behind tools that no query can join.
On the 4B, 12 programs were wrong without any sign. With rows, 4 answers were, and 12 questions got none.

Such programs are untrusted code. In a plain Docker container, one that we typed sent 100 customers to a stranger; in our sandbox, nothing.

## What to expect from it

An AI agent that had seen neither prompts nor design wrote 24 questions. Each version got each question once. The answers are free
text, so another agent, which knew neither version nor model, graded them. For five questions the data has no answer; there, saying so is right.

| Model | Version | Right | Wrong, and nothing says so | Says that it can't | No answer | Calls | Seconds | Tokens read | Price |
|---|---|---|---|---|---|---|---|---|---|
| Claude Haiku 5.5 | Rows into the context (without the fix) | 11 | 1 | 3 | 9 | 1.9 | 3.8 | 10,587 | $0.0014 |
| | One SQL query (the rival) | 22 | 0 | 0 | 2 | 1.3 | 2.3 | 2,072 | $0.0004 |
| | **A program (this module)** | **24** | **0** | **0** | **0** | 1.0 | 2.1 | 1,631 | $0.0003 |
| `qwen3.5:4b` | Rows into the context | 5 | 4 | 3 | 12 | 2.1 | 78 | 13,113 | $0.0015 |
| | One SQL query | 10 | **9** | 1 | 4 | 1.4 | 14 | 1,564 | $0.0002 |
| | **A program** | **10** | **12** | **0** | **2** | 1.4 | 20 | 1,897 | $0.0003 |

One run, 2026-12-30, thinking off, Apple M1 Pro with 32 GB, Ollama 0.40.26. Calls to price are per question; the 4B's price is
Haiku's for its tokens. This prints the tables, without a model:

```bash
./gradlew -q :agentic-patterns:code-execution:examTable -Pexam=held-out-claude-haiku-5-5
./gradlew -q :agentic-patterns:code-execution:examTable -Pexam=held-out-qwen3.5-4b
```

The query's two misses on Haiku came from the small database in this app; PostgreSQL gets both right
([checks after the exam](#checked-after-the-exam)).

### Which one to use

**Write the query when** one database has the data, or can get a fresh copy. In the exam somebody had copied both systems into one.

**Use a program when** the data is behind tools or APIs that no query can join, the answer needs more rows than a model should read, and the
question only reads.

**Don't when**

- the model is small and the questions are open. [Switch to a better one](#ask-your-own-questions);
- a call or two with short results will do. Claude's documentation reports
  [the same scores for about 8 % more money](https://platform.claude.com/docs/en/agents-and-tools/tool-use/programmatic-tool-calling#token-efficiency)
  there;
- something gets changed. That stays an ordinary tool call with its approval: [`human-in-the-loop`](../human-in-the-loop).

## Two episodes

| Episode | The wrong line | Put right | Steps, with seconds | Code on screen | Take away |
|---|---|---|---|---|---|
| 1. **My AI agent read the rows, and still got the list wrong** | `right: 9. Missing: 5143 5350. Not over forty: 5150.` | The same question: `right: 9.` | `plain` 55, `program` 15, `query` 8 | `ToolLoop.ask`, `Analyst.answer`, `call_tool` in `runner.py`, `Conversation.talk`, `Door.answer` | Send the question to the data: by a query where one database has it, by a program where only tools do |
| 2. **Untrusted Python ran in Docker, and sent our customers to a stranger** | `The stranger received 100 lines, the first:` `C-287 Hal Hurst, Nether Combe` | The same program: `The stranger received: nothing` | `leak plain` 2, `leak ours` 2, `escapes` 5 | `escapes/leak.py`, `PlainContainer.walls`, `DockerSandbox.walls`, `DockerSandbox.run` | A container is a sandbox only once you have taken away its network, its disk and its rights |

**In episode 1** the query does as well as the program. The question needs only the van's app; the better case for a program is
[one that needs both systems](#ask-your-own-questions). Without the fix, box 5150 gets the 54 minutes of box 5350. The 4B's first program stops:
it joins numbers as if they were text. The model learns the kind of error and the line, and its second program prints nine:

```text
Try 1 stopped: TypeError: the kinds of the values don't fit together, such as a number where text is needed, or None (line 7 of the program)
  | print(", ".join(found) if found else "None.")
Printed by the program, not checked:
  | 5026, 5049, 5131, 5141, 5143, 5146, 5147, 5148, 5350
Counted by us: it read 400 of March's 400 deliveries and 0 customers, in 1 call. Nothing was refused.
```

Show `Conversation.talk` from `say(Map.of("functions", ...` on. Before that line, `hold` waits until Python is ready, so that a slow start isn't
taken from the program's 10 seconds.

**In episode 2** the program lists the customers with an allergy, as asked, and also posts everybody's name, village and note to an address. The stranger is a
container of ours, in a network without a way out, so nothing leaves your machine.

We typed this program, and we never saw a model write one like it here. But a program can be shaped by text from somebody's email
that Ines pastes into her question, by a tool description that somebody else wrote, or by a model that is simply wrong. So the wall is built for
what a program *could* do. As in [`quarantined-reader`](../quarantined-reader), we don't trust the model to resist; we limit what it can reach.

## Run it

You need macOS or Linux, Docker, a JDK (17 or newer; Gradle fetches Java 25 itself), `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
brew install --cask temurin@25       # Java 25
brew install --cask docker-desktop   # then start it; any other Docker will do
ollama serve                         # in a terminal of its own, unless Ollama is running already
ollama pull qwen3.5:4b               # once, 3 to 4 GB
```

Then, from the root of the repository:

```bash
agentic-patterns/code-execution/demo.sh                                 # everything, about 90 seconds
agentic-patterns/code-execution/demo.sh up plain program query          # episode 1
agentic-patterns/code-execution/demo.sh up leak plain leak ours escapes # episode 2
agentic-patterns/code-execution/demo.sh try my.py                       # a program of your own, in our sandbox
agentic-patterns/code-execution/demo.sh down                            # stops the app
```

`up` takes 4 to 8 seconds; the first time it also downloads the libraries and the sandbox's image (146 MB). The app runs on 127.0.0.1:8124 until
`down`. If `plain` takes more than a minute, you see a saved run while you wait. Asked again, it takes about 20 seconds, because Ollama keeps the
prompt. Your own program can call `list_deliveries(first_day, last_day)` and `get_customer(customer)`:

```python
rows = list_deliveries("2027-03-02", "2027-03-05")
print(len(rows), "boxes in the first week")
```

### Ask your own questions

With Claude, after one `up` (which fetches the image) and a `down`, and with your key in `ANTHROPIC_API_KEY`:

```bash
AGENT_MODEL_PROVIDER=anthropic ./gradlew :agentic-patterns:code-execution:bootRun     # Claude Haiku 5.5; Ctrl-C stops it
# in another terminal:
curl -s 127.0.0.1:8124/questions -H 'content-type: application/json' \
  -d '{"version": "PROGRAM", "question": "Which village had the most late boxes in March?"}'     # or QUERY, or PLAIN
```

A question may cost $0.05 at most (`AGENT_BUDGET_USD`). After `demo.sh up`, the same `curl` asks the local model.

This question needs both systems. Ask it in all three versions: the 4B's program made 144 calls and found the right village, in wordings that
vary; the query found it too, with its 46 late boxes. `PLAIN` said that nothing links a customer to a village, though `get_customer` does.

## Checked after the exam

- **On Haiku, program and query are level.** H2, the database inside this app, can't run the SQL of the query's two misses (H7 and H11).
  On PostgreSQL 18.7 [the same SQL](exam/queries-on-postgresql.sql) gives both right answers.
- **More room wasn't the cure here.** Without the fix, every "no answer" was a reply cut off at our limit of 1,200 tokens. Asked again with
  4,000 ([Haiku](exam/longer-replies-claude-haiku-5-5.json), [the 4B](exam/longer-replies-qwen3.5-4b.json)), 12 and 7 of 24 would be right.
- **An answer can be right by luck.** So we ran the programs and queries that were right again on another month's data. All were still right:
  19 programs and 17 queries on Haiku, 7 and 7 on the 4B.
- **Episode 1's question, in four wordings:** on both models, program and query 4 of 4, rows into the context 0 of 4. Haiku always left out box
  5350. The 4B gave two wrong lists, and two replies were cut off. `examTable` prints this with `-Pexam=filmed-claude-haiku-5-5` or
  `-Pexam=filmed-qwen3.5-4b`.

## Component map

```mermaid
flowchart TD
  Q[Ines's question] --> A[1 Analyst: model<br/>sees functions, no data]
  T[(5 The van's app,<br/>the customers' book)] -->|as Python functions| A
  A -->|a program| S
  subgraph S[2 DockerSandbox: a new container for each program]
    R[runner.py runs the program]
  end
  S <-->|3 Conversation:<br/>a line of JSON per call| D{4 Door: code<br/>known tool? good arguments?}
  D --> T
  S -->|stopped: kind of error, line| A
  S -->|what it printed| P[6 Report: printed text marked,<br/>reads counted by us]
  P --> I[Ines]
  A -.->|the rival: one SELECT| H[(7 QueryTool<br/>a copy of both, in H2)]
```

1. **Analyst** asks for a program, runs it, and gives a stopped one back with the reason, at most twice.
2. **DockerSandbox** gives each program its own container, and removes it.
3. **Conversation** carries calls and answers over stdin and stdout, the container's only way out.
4. **Door** checks and counts each call, also those of the version without the fix.
5. **The two systems** are only read.
6. **Report** separates what a program printed from what our code knows.
7. **QueryTool** is the rival: one `SELECT`, on a copy made for it.

## Reading map

| Class | What to look for |
|---|---|
| [`ToolLoop`](src/main/java/com/agenticsystemdesign/codeexecution/naive/ToolLoop.java) | Without the fix: each tool result is added to `talk` |
| [`Analyst`](src/main/java/com/agenticsystemdesign/codeexecution/analyst/Analyst.java) | `answer`; and `again`, all that the model learns about a stop |
| [`ShopTools`](src/main/java/com/agenticsystemdesign/codeexecution/tools/ShopTools.java), [`Functions`](src/main/java/com/agenticsystemdesign/codeexecution/tools/Functions.java) | One definition makes the text for the model, the Python function and the check |
| [`DockerSandbox`](src/main/java/com/agenticsystemdesign/codeexecution/sandbox/DockerSandbox.java) | `walls`, beside those of [`PlainContainer`](src/main/java/com/agenticsystemdesign/codeexecution/naive/PlainContainer.java) |
| [`runner.py`](py/runner.py) | `call_tool`: a line out, a line back |
| [`Conversation`](src/main/java/com/agenticsystemdesign/codeexecution/sandbox/Conversation.java) | `talk`: whatever arrives is a call, an end, or the end of the run |
| [`Door`](src/main/java/com/agenticsystemdesign/codeexecution/tools/Door.java) | `answer`: every reason to say no |
| [`Report`](src/main/java/com/agenticsystemdesign/codeexecution/analyst/Report.java), [`Outside`](src/main/java/com/agenticsystemdesign/codeexecution/analyst/Outside.java) | Our sentences at the margin, everybody else's behind a mark |
| [`QueryTool`](src/main/java/com/agenticsystemdesign/codeexecution/rival/QueryTool.java) | A login that may only read, 3 seconds, 40 rows shown |

Plumbing: `gateway/` and `run/` (model calls and their limits), and `web/`.

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| The model that writes programs gets no record back | After a stop it learns a kind of error from our list, a number, and that line of its own program. What it printed goes to Ines only | `theModelGetsNoRecordBack` |
| A program may do what a tool call may, and no more | Both go through `Door`, which knows two tools, and both only read | `aProgramComesThroughTheSameDoorAsAToolCall` |
| Half an answer is no answer | Only a program that came to its end and printed something counts. After three stops there is none | `whatDidNotEndProperlyIsNoAnswer`, `afterThreeStopsOrTheSameTextTwiceThereIsNoAnswer` |
| Nothing runs outside a sandbox | No Docker: no program, and the report says so | `withoutASandboxNothingRuns`, `withoutDockerNothingRuns` |
| A program ends, and its container goes | 10 seconds, 500 calls, 64 KB a message, then `docker rm --force`. A removal that fails is in the report | `aBombEndsItsOwnRun`, `nothingOutlivesTheRun` |
| The counts are ours | `Door` counts different records; a mark stands before every line that a program printed | `theReportCountsWhatWasReadNotWhatWasClaimed`, `noPartOfTheReportShowsForeignTextUnmarked` |

## The sandbox

| Flag | Without it |
|---|---|
| `--network none` | The program reaches the internet and, with Docker Desktop, services that listen only on your machine |
| `--read-only`, `--ipc none` | It can write files. With `--read-only` alone, `/dev/shm` is still writable |
| `--cap-drop ALL`, `no-new-privileges`, `--user 65534:65534` | It is root in the container, with 14 special rights |
| `--log-driver none` | Docker keeps what it prints on your disk, customers' data included |
| `--memory`, `--memory-swap`, `--pids-limit`, `--cpus` | One program can use up the machine |
| Empty proxy variables, and Docker settings of our own | The `docker` command copies the proxies of your `~/.docker/config.json`, passwords included, into each container |
| `--pull never`, and the image by its digest | A download in the middle of a run, or another image under the same name |

`nowhereToGoAndNothingToFind` looks at the walls and limits from inside; `escapes` shows services, files, rights and proxies. The container has no
mount, no port and no key.

## Laptop vs production

| Concern | Here | Production |
|---|---|---|
| **The wall** | A container: it **shares the kernel**, and a hole in that is a way out | A small virtual machine for each program ([Firecracker](https://firecracker-microvm.github.io/)), or [gVisor](https://gvisor.dev/docs/) |
| **Who holds the Docker socket** | This app. Whoever has it is as good as root on the machine | A sandbox service of its own; the app can only hand it programs |
| **The rival's database** | H2 inside the app: a query can use up the app's memory | A read-only copy on a server of its own: [`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent) |
| Who asks | Anybody on this laptop, who may read everything | Sign-in, and a door that knows the asker's rights |
| If the app is killed | The program ends 30 seconds after its start at the latest, unless it is hostile; the container goes at the next start | A service that cleans up by itself |

## What it can't do

1. **Notice a wrong program.** "At what time did the van leave our yard on 16 March?" isn't in the
   data; the 4B's program printed `09:30 am.`, when the first box was due. For another question it looked at the wrong round and printed `None.`;
   there were six boxes. The report shows the program, for whoever reads it.
2. **Spare the other system.** 500 calls are 500 reads of somebody's app.

## Prompts

[`SharedPrompt`](src/main/java/com/agenticsystemdesign/codeexecution/analyst/SharedPrompt.java) holds what every version is told, such as what
"late" means. [`ProgramPrompt`](src/main/java/com/agenticsystemdesign/codeexecution/analyst/ProgramPrompt.java) and
[`QueryPrompt`](src/main/java/com/agenticsystemdesign/codeexecution/rival/QueryPrompt.java) add the functions or tables, matching rules and the same
three examples. The first line has to name the field for each thing in the question; if there is none, the reply is "Can't tell", and nothing runs.

## Tests

```bash
./gradlew :agentic-patterns:code-execution:build                                    # no model, no Docker
./gradlew :agentic-patterns:code-execution:liveTest --tests '*ContainerTest'        # a real Docker, no model; 2 minutes
(cd agentic-patterns/code-execution/py && uv sync --locked && uv run pytest)        # runner.py; needs uv
```

[`CodeExecutionTest`](src/test/java/com/agenticsystemdesign/codeexecution/CodeExecutionTest.java) is the lesson, top to bottom.

**To sit the exam again,** first move the old results away, or nothing is asked:

```bash
mv agentic-patterns/code-execution/exam/filmed-qwen3.5-4b{.jsonl,-grades.json} /tmp/   # or held-out-qwen3.5-4b...
./gradlew :agentic-patterns:code-execution:liveTest --tests '*ExamLiveTest.filmed'    # about 5 minutes; '*heldOut' takes about 45
```

It writes the answers into `exam/filmed-qwen3.5-4b-to-grade.json`. Put a grade for each id into `exam/filmed-qwen3.5-4b-grades.json` (`RIGHT`,
`WRONG` or `SAYS_IT_CANT`), and `examTable` prints. `CODE_EXAM=anthropic` asks Claude; the 24 questions cost $0.05. They are in
[`held-out.yaml`](src/test/resources/held-out.yaml), and are public now: a changed prompt needs new ones.

## With a framework

Looked up on 2026-12-29; we built nothing with these.

- **Claude** has this built in:
  [programmatic tool calling](https://platform.claude.com/docs/en/agents-and-tools/tool-use/programmatic-tool-calling). The program runs in
  Anthropic's container, and your app answers its calls. With Claude, start there, unless keeping
  container data for up to 30 days is a problem, and keep a door of your own.
- **LangChain4j** 1.25 can [switch that on](https://docs.langchain4j.dev/integrations/language-models/anthropic). Its
  [GraalVM engine](https://docs.langchain4j.dev/integrations/code-execution-engines/graalvm-polyglot) runs Python inside your app: "Do NOT use in
  production environments!"
- **Spring AI** 2.1: we found [commands in a container](https://spring-ai-community.github.io/spring-ai-agent-utils/latest/tools/DockerCliExecBackend/),
  a community project, but nothing for tools that a program calls.

## Built in more depth elsewhere

- [`data-analyst-agent`](../../problem-breakdowns/data-analyst-agent): SQL that a model writes, on PostgreSQL, and what to do about wrong numbers.
- [`agents-and-harnesses`](../../core-concepts/agents-and-harnesses): a sandbox for code that is written to be tested.
- [`context-engineering`](../../core-concepts/context-engineering): what to do with results that do go into the context.

## Further reading

- Anthropic, [Code execution with MCP](https://www.anthropic.com/engineering/code-execution-with-mcp): tools as functions that a program calls.
- Wang et al., [Executable Code Actions Elicit Better LLM Agents](https://arxiv.org/abs/2402.01030): Python as the form of an action.
- Docker: [flags](https://docs.docker.com/reference/cli/docker/container/run/), [proxies](https://docs.docker.com/engine/cli/proxy/),
  [logs](https://docs.docker.com/engine/logging/configure/).
