Output of the probes on 2026-12-31. `qwen3.5:4b`, thinking off, Ollama 0.40.26 on an Apple M1 Pro. No key was used.

| File | From |
|---|---|
| `LcTools.txt`, `LcSteps.txt`, `SpringAi.txt` | `run.sh <name>`: the documented forms, no model |
| `checks.txt`, `breaks.txt`, `kill.txt` | `run.sh sketch Checks`, `breaks.py`, `run.sh sketch Kill ours` and `hand`, no model |
| `live-film-t0.txt`, `live-flow-*`, `live-plain-t0.txt` | the final sketch: `LiveFilm0 8`, `LiveFlow ours\|hand ...` in two parts each, `LiveSmall plain 1 0` |
| `live-flag-t0.txt` | `LiveMark flag 1 0`: what the 4B asks for on every wording, with the prompt of round 3, which is the final one |
| `live-film-first-letters.txt`, `live-film-8.txt` | `LiveFilm 8` at the provider's temperature, with the first and the second letters of the dropped episode; sketches of rounds 4 and 5 |
| `earlier-prompts/` | rounds 1 and 3, with prompts that were changed afterwards |

Round 4's two `live-flow` files were deleted by mistake; the plan uses nothing from them.
In the flows the script plays the person: it answers no up to three times.
