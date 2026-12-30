# Four workflows with LangChain4j, and the lines you still write

A route, a chain, parallel branches and a loop, built with LangChain4j's workflow builders. (This page is a stub.)

To run it you need [Ollama](https://ollama.com) with `qwen3.5:4b`, a JDK, `curl` and `jq`. In one terminal `ollama serve`, then
`ollama pull qwen3.5:4b`, then `frameworks/workflows/demo.sh`, which starts the app on 127.0.0.1:8137 and shows every step.
`demo.sh up route` runs single steps, `demo.sh down` stops the app, and `./gradlew :frameworks:workflows:liveTest` measures.
`./gradlew :frameworks:workflows:liveTables` prints the tables from the answers in `saved/`; with `--args=build/live`, from your own.

Limits: exactly one team is no proof that it cancels the right thing. Told "We won't need the badminton court after all", the
right team cancelled her studio in one measured run, and asked back in the next, which is the saved one. That takes her yes
before the write, which is the lesson of [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop); LangChain4j has a step for it, `humanInTheLoopBuilder`.
The chain's gate is as good as the museum's file: a wrong name that fits the years passes. An empty label or revision ends its chain or loop, because no agent that writes a text is sent back. Closing the browser
stops nothing; the run's own limits do.
