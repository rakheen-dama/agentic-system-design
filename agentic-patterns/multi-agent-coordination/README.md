# Multi-agent coordination

Three AI agents plan one party: music, supper and games, for three rooms and one budget. Each booking is checked where it lands,
against what stands there now and against the version of the letter that it was chosen from.

The write-up follows once the exam has been sat. Until then: how to run it.

```bash
ollama serve                 # native on macOS, in another terminal
ollama pull qwen3.5:4b

agentic-patterns/multi-agent-coordination/demo.sh up map team      # the failure, and the same letter put right
agentic-patterns/multi-agent-coordination/demo.sh reader stale again
agentic-patterns/multi-agent-coordination/demo.sh letter "We are 60, from five until ten. ..."
agentic-patterns/multi-agent-coordination/demo.sh down
```

The app answers on 127.0.0.1:8125. It needs Java 25 (Gradle fetches it), Ollama, `curl` and `jq`; no database and no Docker.

```bash
./gradlew :agentic-patterns:multi-agent-coordination:check                     # tests, without a model
EXAM=filmed ./gradlew :agentic-patterns:multi-agent-coordination:liveTest      # the demo's letter in four wordings, every version
./gradlew :agentic-patterns:multi-agent-coordination:examTable --args=build/exam   # its table again, without a model
```

**`liveTest` costs real money if your shell exports `AGENT_MODEL_PROVIDER=anthropic` and `ANTHROPIC_API_KEY`.** It stops at $0.15 for all its starts
together: `exam/ledger/billed.jsonl` has a line for every call, before it is sent. To spend more, move that file away by hand. Otherwise it asks the local
model, and the ledger counts shadow prices.

`demo.sh table` shows `exam/*-table.txt`: what `examTable` printed for the results that are saved beside it.
