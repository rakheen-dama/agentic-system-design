# Ask a person first, with LangChain4j

A refund that a person has to approve: the form in LangChain4j's documentation, ours with one more condition, and the
same by hand. This README is a stub until the measured run.

```bash
ollama serve                             # native on macOS; in another terminal:
ollama pull qwen3.5:4b
frameworks/approvals/demo.sh             # up, page, ours, by-hand, restart
frameworks/approvals/demo.sh down
./gradlew :frameworks:approvals:build    # no model, no Docker
./gradlew :frameworks:approvals:liveTest # the letters, against the local model
```

The app answers on 127.0.0.1:8138. **Nobody checks who clicks:** put Spring Security in front of `/cards` before you copy
this.
