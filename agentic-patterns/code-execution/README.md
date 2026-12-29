# Code execution: send the question to the data

Being written. The app answers questions about a veg box round by letting the model write a small Python program, which runs in a sandbox and
calls our tools.

    ollama serve                                      # in another terminal
    ollama pull qwen3.5:4b
    agentic-patterns/code-execution/demo.sh           # every step; needs Docker and Java 25

Its Python part: `(cd py && uv sync --locked && uv run pytest)`.
