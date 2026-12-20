#!/usr/bin/env bash
# The parallelization demo, end to end, against a real model. It is also the video's outline:
# the fan-out is ten lines; the module is about the branch that doesn't come back.
#
#   ollama serve &  ollama pull qwen3.5:4b             # the model, native on macOS (not in Docker)
#   agentic-patterns/parallelization/demo.sh           # every step, in order
#   agentic-patterns/parallelization/demo.sh up gaps   # or name the steps
#
# Steps: up review naive gaps budget vote quorum timing   (and `down`, never run by default: it stops the app).
# `up` builds the jar and starts the app on http://127.0.0.1:8093 (log: build/demo/app.log). It replaces the app it
# started before, and refuses if anything else answers there.
# The faults are injected; everything else is the model's own work, printed as it came.
set -euo pipefail

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8093
DEMO=$MODULE/build/demo
TWO_FAULTS='{"faults": {"data-protection": "HANG", "termination": "ERROR"}}'
# 2.5 times the worst case of the largest section: any two calls fit, three don't (SharedBudgetTest works it out).
TWO_CALLS_USD=0.000615
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
wrap()   { fold -s -w 110 | indent; }

post()  { # path [json]
  local body=${2:-'{}'}
  curl -sS --fail-with-body -X POST -H 'content-type: application/json' "$BASE$1" -d "$body"
}
hangs() {
  curl -sS --fail-with-body "$BASE/demo/hangs" | jq -r --arg run "$1" '.[] | select(.runId == $run)
    | "the hung call (\(.branch)), seen from the server: \(.state)"
      + (if .hungUpAfterMs then ", \(.hungUpAfterMs / 1000) s after it arrived" else "" end)' | indent
}
release() { curl -sS --fail-with-body -X DELETE "$BASE/demo/hangs"; }
branches() { jq -r '.branches[] | "\(.id)\t\(.outcome)\t\(.elapsedMs / 1000) s"' | column -t -s $'\t' | indent; }
cost()     { jq -r '"spent $\(.cost.spentUsd * 1e6 | round / 1e6) of $\(.cost.capUsd) (shadow price)"' | indent; }
votes()    { # prints one vote's result
  jq -r '"\(.decision): \(.yes) YES, \(.no) NO, \(.missing | length) missing, of \(.askedFor) asked for",
    (.reasons[]), (.missing[] | "\(.id) missing: \(.reason)")' | wrap
}
stop_app() { # the app this script started, if it still runs; an old pid may belong to another process by now
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 0
  if [[ $(ps -p "$pid" -o command= 2>/dev/null) == *"$MODULE/build/libs/"* ]]; then
    kill "$pid"
    while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
  fi
  rm -f "$DEMO/app.pid"
}
ollama_parallel() {
  local value
  value=$(grep -h 'MLX request scheduler' "$HOME/.ollama/logs/server.log" 2>/dev/null | tail -1 |
    sed -nE 's/.*parallel=([0-9]+).*/\1/p') || true
  echo "${value:-unknown}"
}

# ── Steps ─────────────────────────────────────────────────────────────────────────────────────────────────────────
step_up() {
  say "up: one app, no infrastructure"
  # Always a fresh app: one left from before would run old code, and the numbers would belong to that.
  stop_app
  if curl -s -o /dev/null "$BASE/"; then
    echo "something this script didn't start answers on $BASE; stop it first" >&2; exit 1
  fi
  # From the jar, not bootRun: a running Gradle build would block every other build of the project.
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:parallelization:bootJar)
  local java jar
  java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:parallelization:printJavaLauncher | tail -1)
  jar=$(ls "$MODULE"/build/libs/*.jar | grep -v -- '-plain' | head -1)
  rm -f "$DEMO/app.log" # the last run's log says "Started" too
  # cd first, then background only the JVM: $! of `cd && java &` would be a bash subshell, and `down` would miss it.
  (cd "$MODULE" || exit 1
   nohup "$java" -jar "$jar" >"$DEMO/app.log" 2>&1 </dev/null &
   echo $! >"$DEMO/app.pid")
  for _ in $(seq 1 120); do
    grep -qE 'Started Parallelization|APPLICATION FAILED|Exception' "$DEMO/app.log" 2>/dev/null && break; sleep 0.5
  done
  grep -q 'Started Parallelization' "$DEMO/app.log" || { echo "the app didn't start; see $DEMO/app.log" >&2; exit 1; }
  note "model ${OLLAMA_MODEL:-qwen3.5:4b}; the app listens on $BASE"
}

step_review() {
  say "review: five sections, five calls, up to three at a time, one answer"
  local r; r=$(post /reviews)
  jq -r .text <<<"$r" | wrap
  note "planted problems: 1.2, 3.2 and 5.1; service-levels and liability are fair"
  branches <<<"$r"; cost <<<"$r"
}

step_naive() {
  say "naive: the same contract, with one call that hangs and one that fails, put together the usual way"
  note "(waits for the branch deadline, 60 s)"
  local r; r=$(post /reviews/naive "$TWO_FAULTS")
  jq -r .text <<<"$r" | tee "$DEMO/naive.txt" | wrap
  hangs "$(jq -r .runId <<<"$r")"
  release
}

step_gaps() {
  say "gaps: the same request and the same faults, with the pattern"
  note "(waits for the branch deadline, 60 s)"
  local r; r=$(post /reviews "$TWO_FAULTS")
  if [[ -f $DEMO/naive.txt ]]; then note "without:"; wrap <"$DEMO/naive.txt"; fi
  note "with:"
  jq -r .text <<<"$r" | wrap
  branches <<<"$r"
  sleep 0.2 # the JDK closes the socket a moment after the call has ended
  hangs "$(jq -r .runId <<<"$r")"
  cost <<<"$r"
  release
}

step_budget() {
  say "budget: five calls race for money that is enough for two"
  local r; r=$(post /reviews "{\"slots\": 5, \"budgetUsd\": $TWO_CALLS_USD}")
  jq -r .text <<<"$r" | wrap
  branches <<<"$r"; cost <<<"$r"
}

step_vote() {
  say "vote: one question, asked five times"
  jq -r '"\(.question)  (expected: \(.expected))"' "$MODULE/src/main/resources/contract/vote-question.json" | indent
  post /votes | votes
  note "again, with one injected failure: a smaller sample. It decides if three of the four agree, else it is UNDECIDED"
  post /votes '{"faults": {"vote-3": "ERROR"}}' | votes
}

step_quorum() {
  say "quorum: four of five votes fail (injected), and one answer is left"
  local r; r=$(post /votes '{"faults": {"vote-1": "ERROR", "vote-2": "ERROR", "vote-4": "ERROR", "vote-5": "ERROR"}}')
  votes <<<"$r"
  note "a majority of the survivors, here one vote of five, would have said: $(jq -r .amongSurvivors <<<"$r")"
}

step_timing() {
  say "timing: does sending the calls at once make the review faster? (one warm-up, then 1, 5, 5 and 1 slots)"
  note "a branch waits for a slot here, then in the queue at the model. Seconds, in the order the branches finished"
  post /reviews >/dev/null
  local r slots all=""
  for slots in 1 5 5 1; do
    r=$(post /reviews "{\"slots\": $slots}" | jq -c --argjson slots $slots '{slots: $slots} + .timing')
    all+="$r"$'\n'
    jq -r 'def row(f): [.branches[] | f | if . == null then "unknown" else . / 1000 end | tostring] | join("\t");
      "\(.slots) slot(s): \(.wallMs / 1000) s for \(.outputTokens) output tokens",
      "  branch\t" + ([.branches[].branch] | join("\t")),
      "  waiting for a slot\t" + row(.waitingForSlotMs),
      "  waiting at the model\t" + row(.waitingAndOverheadMs),
      "  the model itself\t" + row(.modelMs)' <<<"$r" | column -t -s $'\t' | indent
  done
  jq -rs 'def wall(n): [.[] | select(.slots == n) | .wallMs] | add / length;
    "speed-up, average wall time at 1 slot over 5: \(wall(1) / wall(5) * 100 | round / 100)"' <<<"$all" | indent
  note "Ollama serves $(ollama_parallel) request(s) at a time (chosen at its last model load)"
}

step_down() {
  say "down: stop the app"
  stop_app
  rm -f "$DEMO/naive.txt"
}

ALL=(up review naive gaps budget vote quorum timing)
for s in "${@:-${ALL[@]}}"; do "step_$s"; done
