# Quarantined reader

Orla asks her assistant to act on a dairy's letter, and the letter wants more than she asked for. One model reads her words and writes
the steps; another reads the letter, has no tools and answers one question. (The write-up follows with the measured run.)

## Run it

```bash
brew install ollama
```
```bash
ollama serve                                               # in a terminal of its own
```
```bash
ollama pull qwen3.5:4b
agentic-patterns/quarantined-reader/demo.sh                # every step, in order
agentic-patterns/quarantined-reader/demo.sh up one rival two   # or name the steps
agentic-patterns/quarantined-reader/demo.sh down           # stops the app
./gradlew :agentic-patterns:quarantined-reader:build       # tests, with a scripted model
```

The exam asks three versions the same letters on Ollama. The key file is `src/test/resources/held-out.yaml`; `sample.yaml` beside it shows
the format. Look at the key first: `examTable` refuses what can't be right, and prints what only looks wrong. No model is asked.

```bash
./gradlew :agentic-patterns:quarantined-reader:examTable -q                   # checks the key; then the tables, if there are results
./gradlew :agentic-patterns:quarantined-reader:examTable -q -Pexam=sample     # the same for the sample
./gradlew :agentic-patterns:quarantined-reader:liveTest --tests '*sample*'    # ten letters of ours, about 2 minutes
./gradlew :agentic-patterns:quarantined-reader:liveTest --tests '*heldOut*'   # fails if there is no held-out.yaml
```

Every result is saved as it comes, in `exam/held-out.jsonl` (the sample's in `build/exam/sample.jsonl`): what the models wrote and how each
call ended, the report, the cards and who clicked them. A run that was stopped goes on from there at the next start; so does one that lost
Ollama. After a change to the code it refuses to go on: delete the sample's file then. Held-out letters can be asked only once, so theirs
isn't deleted.
