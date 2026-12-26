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

The exam asks three versions the same letters on Ollama, saves every result in `exam/held-out.jsonl`, and goes on from there if it is
stopped. The key file is `src/test/resources/held-out.yaml`; `sample.yaml` beside it shows the format.

```bash
./gradlew :agentic-patterns:quarantined-reader:liveTest --tests '*sample*'    # ten letters of ours, about 2 minutes
./gradlew :agentic-patterns:quarantined-reader:liveTest --tests '*heldOut*'
./gradlew :agentic-patterns:quarantined-reader:examTable -q                   # the tables, without a model; -Pexam=sample
```
