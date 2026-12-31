Output of the probes on 2026-12-31. `qwen3.5:4b`, thinking off, temperature 0, Ollama 0.40.26 on an Apple M1 Pro. No key was used.

| File | From |
|---|---|
| `LcTools.txt`, `LcSteps.txt`, `SpringAi.txt` | `run.sh <name>`: the documented forms, no model |
| `checks.txt`, `checks-1.26.0.txt` | `run.sh sketch Checks`, no model; the second with LangChain4j 1.26.0 (`classpath/` built with `-Plc=1.26.0 -Plcb=1.26.0-beta36`) |
| `kill.txt`, `days.txt`, `breaks.txt` | `run.sh sketch Kill`, `run.sh sketch Days 500`, `breaks.py`, no model |
| `live-page.txt`, `live-ours.txt`, `live-by-hand.txt` | `run.sh sketch LiveFlow page late`, `... ours yes,late,no,nothing`, `... by-hand yes,late,no,nothing`: the numbers of the plan's section 9 |
| `live-film.txt` | `run.sh sketch LiveFlow film 8` |
| `round-1/`, `round-2/` | earlier wordings, where the model still wrote the letter after a click: why it no longer does |
| `round-3/` | by hand and the film once more, when the model still wrote a letter while the card waits |

In the flows the script plays the person. A card that nobody wanted gets a no.
