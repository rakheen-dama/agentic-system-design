# Deep research agent: count who found it out, not who says it

Would new street lights save a town 72 percent of the electricity? Seven pages say so: the seller's press release, and
six that have it from there. This module asks each page how it knows, and lets code count who says that they found it
out. Everything about lamps in here is invented, as are all towns, firms, papers and studies.

*The write-up follows with the measured results.*

## Run it

    ollama serve                                       # native on macOS; in another terminal:
    ollama pull qwen3.5:4b
    problem-breakdowns/deep-research-agent/demo.sh     # every step; the steps are listed at the top of the file
    problem-breakdowns/deep-research-agent/demo.sh down

It needs Java 25 (Gradle fetches one), Docker for Postgres, `jq` and `curl`. Tests: `./gradlew
:problem-breakdowns:deep-research-agent:build`; they reach no model.
