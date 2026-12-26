# Memory: the assistant that sent us to a neighbour who no longer has the key

**Stub.** The write-up and the measured numbers follow after the code review. This page says how to run the module.

Dunmallow Pianos, an invented tuning workshop, asks an assistant how to get in at a customer's. Plain notes keep the old
key beside the new one. Here a **customer file** points at the customer's own sentences, each with the day it began to hold,
and **a fact ends where the next one begins**.

## Run it

You need Docker, a JDK, `jq`, and [Ollama](https://ollama.com) with the model:

```bash
brew install ollama jq
ollama serve                      # in another terminal
ollama pull qwen3.5:4b            # about 3-4 GB
```

```bash
core-concepts/memory/demo.sh                                      # every step, about seven minutes
core-concepts/memory/demo.sh up plain read vera file vera ask vera   # one episode; `up` first
core-concepts/memory/demo.sh down                                 # stops the app and Postgres that `up` started
```

| Episode | Steps after `up` |
|---|---|
| 1. The key that opens the old house | `plain`, `read vera`, `file vera`, `ask vera` |
| 2. A new message isn't always a correction | `latest`, `read mina`, `exception` |
| 3. The whole history in the prompt | `record`, `read rosa`, `ask rosa`, `sizes` |
| 4. An agent that tidies its own memory | `self-tidy`, `read hugh`, `tidy`, `desk`, `settle` |
| 5. Delete that | `read hugh`, `forget-note`, `forget`, `kept` |

[`demo.http`](demo.http) has every request by itself. The app is on 127.0.0.1:8122, Postgres on 127.0.0.1:25443 (compose project
`asd-memory`). `docker compose -f core-concepts/memory/compose.yaml down -v` also removes the data.

## Tests

```bash
./gradlew :core-concepts:memory:test            # the lesson, on a scripted model and a real Postgres
./gradlew :core-concepts:memory:hardeningTest   # races, rights, refusals, random histories
./gradlew :core-concepts:memory:liveTest --tests '*sample*' -i | grep LIVE    # needs Ollama
./gradlew :core-concepts:memory:liveTest --tests '*heldOut*' -i | grep LIVE   # the exam
```

`liveTest` asks every version the same questions, and saves each answer and its cost as it comes, so a later start goes on with what is left of the same money. The questions and their keys are in
`src/test/resources/held-out.yaml`; `sample.yaml` beside it shows the format with one customer.

**Code grades only what is plain.** Every other answer waits in `exam/held-out-verdicts.yaml` in this folder, without the version that gave it, until a reader puts RIGHT, WRONG or NO_ANSWER there. Then the same command asks no model,
and prints the tables. The answers stay in the repository beside the verdicts, so anybody can print them again. A reply that nobody could read has a column of its own.

With `MEMORY_EXAM=haiku` and a key in `ANTHROPIC_API_KEY`, the record and the file sit the exam on Claude Haiku 5.5, for at most $0.10 in all. The app itself has no adapter for Claude.

## Reading the code

Most components are records: the constructor that Spring calls is one line, and all that a class depends on stands in it. The price: a record is final, so Spring can't put a proxy around it, and none can have
`@Transactional` or `@Async`. Every transaction goes through `Tx` instead.
