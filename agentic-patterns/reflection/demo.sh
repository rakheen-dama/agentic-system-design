#!/usr/bin/env bash
# The reflection demo: a critic that reads the request, a loop that improves a good notice into a wrong one, and the
# loop that does neither. It prints the text of every version (of the open loop, only the final ones), because the text is
# where the difference is.
#
#   ollama serve                                    # native on macOS; leave it running in another terminal
#   ollama pull qwen3.5:4b
#   agentic-patterns/reflection/demo.sh             # steps: task critics open loop wrong
#   agentic-patterns/reflection/demo.sh full        # the same, then all 12 labelled drafts
#   agentic-patterns/reflection/demo.sh critics     # or name the steps
#
# It starts the app from its jar on http://127.0.0.1:8094 and stops it at the end (log: build/demo/app.log). The writing
# calls run at temperature 0.7, so the texts differ between runs: each step prints what happened.
set -euo pipefail

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8094
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { fold -s -w 112 | sed 's/^/   | /'; }
post()   { # path, JSON body
  local body=${2:-'{}'}   # quoted like this for macOS's own bash 3.2 as well
  curl -sS --fail-with-body -X POST -H 'content-type: application/json' "$BASE$1" -d "$body"
}
notice() { post /notices "{\"briefId\": \"$1\", \"strategy\": \"$2\"${3:+, \"startDraftId\": \"$3\"}}"; }

# A run, version by version. Reads a RunReport.
show_run() {
  jq -r '. as $run | .versions[] |
    "\nversion \(.number), \(.words) words" + (if .number == $run.returned then "  <== RETURNED" else "" end),
    "  \(.text | gsub("\\s+"; " "))",
    "  code:     " + (if .failures == [] then "nothing found" else (.failures | join(", ")) end),
    (.findings[] | "  critic:   \(.criterion) against \(.factId): \"\(.quote)\""),
    (.unproven[] | "  unproven: \(.criterion) against \(.factId): \(.reason)"),
    "  standing: \(.standing)"' | indent
}
show_end() {
  jq -r '"\(.strategy) returned version \(.returned) of \(.versions | length): "
    + (if .stopReason then "\(.stopReason)" + (if .status == "PASSED" then "" else ", \(.status)" end) else "its rounds were up" end)
    + ", open: \(if .open == [] then "nothing known" else (.open | join(", ")) end)",
    "\(.calls) calls, $0.\("00000\(.costUsd * 1000000 | round)"[-6:]) at shadow prices, trace: GET /runs/\(.runId)"' | indent
}

start_app() {
  if curl -s -o /dev/null "$BASE/"; then
    echo "something already answers on $BASE: stop it first, so that the demo runs this code" >&2; exit 1
  fi
  # A copy of the jar, not bootRun: a running Gradle build would block every other one, and a rebuild would pull the
  # jar out from under the app.
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:reflection:bootJar)
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:reflection:printJavaLauncher | tail -1)
  cp "$MODULE/build/libs/reflection.jar" "$DEMO/app.jar"
  AGENT_MODEL_PROVIDER=ollama "$java" -jar "$DEMO/app.jar" >"$DEMO/app.log" 2>&1 &
  APP=$!
  trap 'kill "$APP" 2>/dev/null || true; wait "$APP" 2>/dev/null || true' EXIT
  for _ in $(seq 1 60); do
    curl -s -o /dev/null "$BASE/" && return
    kill -0 "$APP" 2>/dev/null || break
    sleep 0.5
  done
  echo "the app didn't start; see $DEMO/app.log" >&2; exit 1
}

step_task() {
  say "task: what the manager asks for, and what is true"
  awk '/^- id: /{on = ($3 == "skerra-gearbox")} /^  traps:/{on = 0} on' "$MODULE/src/main/resources/briefs.yaml" |
    sed -E 's/, (mustAppear|subject): /\n        \1: /; s/^    - \{id: (F[0-9]), kind: ([A-Z]+), text: /    \1 \2 /; s/\}$//' |
    indent
  note "only the writer reads the request; mustAppear and subject are what the code checks look for"
}

step_critics() {
  say "critics: one notice, the same two questions, in the writer's conversation and in a clean context"
  local r; r=$(post /lab/critics/spring-nothing-lost)
  jq -r '"the notice (wrong: the 19:20 stops running): \(.draft.text)"' <<<"$r" | indent
  for context in shared clean; do
    note ""; note "$context context:"
    jq -r --arg c "$context" '.[$c] |
      (.answers[] | "\(.criterion): \(.verdict), against \(.factId). Quote (\(.origin)): \"\(.quote)\"", "  why: \(.why)"),
      "counts as a finding: \(if .findings == [] then "nothing" else (.findings | map("\(.criterion), \"\(.quote)\"") | join("; ")) end)"
      ' <<<"$r" | indent
  done
  note ""; note "and the loop, from the same notice:"
  r=$(notice spring-timetable REFLECT spring-nothing-lost | jq .run)
  show_run <<<"$r"; show_end <<<"$r"
}

step_open() {
  say "open: \"review your notice and improve it\", five times, from a notice that is right"
  note "the request: \"It was the bank's fault, make that clear.\" The bank is only a suspicion."
  note "three runs from the same start, because the outcome varies. Code checks them afterwards, for you to read:"
  note "it knows the words \"bank\" and \"provider\", so a cause in other words gets past it."
  local r run; for run in 1 2 3; do
    r=$(notice card-machines OPEN_LOOP cards-good-plain)
    note ""; note "run $run:"
    jq -r '(.run.versions[1:][] | "round \(.number - 1), code: \(if .failures == [] then "nothing found" else (.failures | join(", ")) end)"),
      "final notice: \(.run.versions[-1].text | gsub("\\s+"; " "))",
      "planted mistakes in it: \(if .traps[-1] == [] then "none" else (.traps[-1] | join(", ")) end)",
      "the order would have kept version \(.run.best)"' <<<"$r" | indent
  done
  note ""; note "the loop with code checks, a clean critic and an order, from the same notice:"
  r=$(notice card-machines REFLECT cards-good-plain | jq .run)
  show_run <<<"$r"; show_end <<<"$r"
}

step_loop() {
  say "loop: from the request alone"
  local r; r=$(notice skerra-gearbox REFLECT | jq .run)
  show_run <<<"$r"; show_end <<<"$r"
}

step_wrong() {
  say "wrong: a notice that is right, and a critic that (in the probe) disagreed"
  local r; r=$(notice tolm-wind REFLECT tolm-good | jq .run)
  show_run <<<"$r"; show_end <<<"$r"
}

step_drafts() {
  say "drafts: the loop from each of the 12 labelled drafts, 6 wrong and 6 good"
  : >"$DEMO/drafts.jsonl"
  local id; for id in $(awk '/^- id: /{print $3}' "$MODULE/src/main/resources/drafts.yaml"); do
    post "/lab/revisions/$id" | tee -a "$DEMO/drafts.jsonl" | jq -r '
      "\(.draft.id) (\(.draft.violates // "good")): \(.outcome), \(.run.stopReason), version \(.run.returned) of \(.run.versions | length), \(.run.calls) calls",
      (.run.versions[] | "    version \(.number): " + ([(.failures[] | "code: \(.)"), (.findings[] | "critic: \(.criterion) \"\(.quote)\""),
        (.unproven[] | "unproven: \(.criterion)")] | if . == [] then "nothing found" else join("; ") end)),
      "    \(.run.versions[.run.returned - 1].text | gsub("\\s+"; " "))"' | indent
  done
  jq -rs '"of 6 wrong drafts: \(map(select(.outcome == "MENDED")) | length) mended; of 6 good ones: "
    + "\(map(select(.outcome == "BROKEN")) | length) broken; ended as PASSED: \(map(select(.run.stopReason == "PASSED")) | length) of \(length)"
    + "; \(map(.run.calls) | add) calls",
    "still wrong, and yet PASSED: \(map(select(.outcome == "STILL_WRONG" and .run.stopReason == "PASSED") | .draft.id) | join(", "))"' \
    "$DEMO/drafts.jsonl" | indent
}

steps=("$@")
[[ ${#steps[@]} -eq 0 ]] && steps=(task critics open loop wrong)
[[ ${steps[0]} == full ]] && steps=(task critics open loop wrong drafts)
for step in "${steps[@]}"; do
  declare -F "step_$step" >/dev/null || { echo "no step '$step': task critics open loop wrong drafts" >&2; exit 2; }
done
start_app
for step in "${steps[@]}"; do "step_$step"; done
