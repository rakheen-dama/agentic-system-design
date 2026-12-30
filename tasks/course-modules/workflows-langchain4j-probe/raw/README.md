Output of the probes on 2026-12-30, stack traces, log lines of the originals and paths removed. `qwen3.5:4b`, Ollama on an Apple M1 Pro.

| File | From |
|---|---|
| `checks.txt`, `breaks.txt`, `defaults.txt` | `run.sh sketch ...Checks`, `breaks.py`, `run.sh sketch Defaults` (no model) |
| `live-route-*`, `live-chain-*`, `live-heldout-*`, `live-review-*`, `live-loop-*` | `run.sh sketch Live...`; each starts with its arguments |
| `live-ours-final-code.txt`, `live-loop-ours-*` | our form, with the sketch as it is here. The other `ours` runs came before small changes to the loop's gate, the inputs of the first chain step and the member's pick |
| `live-demo-steps.txt` | one run of each demo step, for its seconds |
| `beside-original-*` | LangChain4j beside the hand-written modules, same prompts (`hand` and `lc4j`) |
| `stub-*` | `run.sh Failures` and so on (no model; keys and passwords in them are made up) |

In `live-loop-*`, `traps` are patterns of the original's grader. One `FAULTY PASSED` in `live-loop-ours-1.txt` is the grader's mistake: "no refunds are automatic" is right.
In the grades of `documented` chains, a museum key `nobody` stands for "nobody from the makers file made it".
The loop's gate was changed once after probes: `spring-nothing-lost` had stopped 8 of 8 times, because one accusation without a quote threw away a good one beside it.
