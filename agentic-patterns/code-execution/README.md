# Code execution: send the question to the data

Being written. The app answers questions about a veg box round: the model writes a small Python program, which runs in a sandbox and calls our tools.

    ollama serve                                      # in another terminal
    ollama pull qwen3.5:4b
    agentic-patterns/code-execution/demo.sh           # every step; needs Docker, jq and Java 25
    ./gradlew :agentic-patterns:code-execution:liveTest --tests '*ContainerTest'       # the sandbox with a real Docker, no model
    ./gradlew :agentic-patterns:code-execution:liveTest --tests '*ExamLiveTest.filmed' # the demo's questions, in four wordings
    (cd agentic-patterns/code-execution/py && uv sync --locked && uv run pytest)       # the runner in the container
