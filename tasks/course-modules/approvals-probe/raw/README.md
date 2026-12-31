Output of the probes on 2026-12-31. `qwen3.5:4b`, thinking off, Ollama 0.40.26 on an Apple M1 Pro. No key was used.

| File | From |
|---|---|
| `LcTools.txt`, `LcSteps.txt`, `SpringAi.txt` | `run.sh <name>`: the documented forms, no model |
| `checks.txt`, `checks-1.26.0.txt`, `breaks.txt`, `kill.txt` | `run.sh sketch Checks` (the second with LangChain4j 1.26.0), `breaks.py`, `run.sh sketch Kill ours` and `hand`, no model |
| `repro-before.txt`, `repro-after.txt` | `run.sh sketch Repro`, no model: a yes used for another call than the one that was read. Before: the sketch of commit e20975db, where the page's form had no handler for wrong arguments. After: the sketch as it is |
| `live-film-t0.txt`, `live-flow-*-1.txt`, `live-flow-*-2.txt`, `live-plain-t0.txt` | the redesigned sketch: `LiveFilm0 8`, `LiveFlow ours\|hand ...` in two parts each, `LiveSmall plain 1 0` |
| `live-flow-*-race.txt` | the race flow again, after one sentence of the till had changed ("nobody has said yes" made the 4B write that it had no request) |
| `live-flag-t0.txt` | `LiveMark flag 1 0`: what the 4B asks for on every wording, with the prompt of round 3, which is the final one |
| `live-film-first-letters.txt`, `live-film-8.txt` | `LiveFilm 8` at the provider's temperature, with the first and the second letters of the dropped episode; sketches of rounds 4 and 5 (`LiveFilm` is gone; `LiveFilm0` replaced it) |
| `earlier-prompts/` | rounds 1 and 3, with prompts and a design that were changed afterwards |

Round 4's two `live-flow` files were deleted by mistake; the plan uses nothing from them.
In the flows the script plays the person: it answers no up to three times.
