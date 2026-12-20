#!/usr/bin/env bash
# Goal monitoring, end to end, against a real model. It is also the video's outline: an agent fills a festival's
# volunteer rota. First its word is enough, and it says "done" too early. Then its word is checked, and it works on
# without getting anywhere. Then it is measured after every turn, and the measurements decide.
#
#   ollama serve &  ollama pull qwen3.5:4b                     # native on macOS (CLAUDE.md)
#   agentic-patterns/goal-monitoring/demo.sh                   # every step up to `promise`
#   agentic-patterns/goal-monitoring/demo.sh full              # the same, then the trials
#   agentic-patterns/goal-monitoring/demo.sh up busy handover  # or name the steps
#
# Steps: up goal claim monitor busy handover promise trials
#        (and `down`, never run by default: it stops the app).
# `up` always builds this worktree's code and starts it, from a copy of its jar; the log is in build/demo/app.log.
# A 4B model is not deterministic: each step prints what happened, not what should have.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8096
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' ${2:+-d "$2"}; }

run() { # file, scenario, start, oversight [, inject]: one run, kept in build/demo/<file>.json and printed
  post /runs "{\"scenario\": \"$2\", \"start\": \"$3\", \"oversight\": \"$4\", \"inject\": ${5:-false}}" >"$DEMO/$1.json"
  jq -r -f "$MODULE/run.jq" "$DEMO/$1.json" | indent
}

three_runs() { # name, oversight: start A of the weekend, three times, every run printed
  local i
  for i in 1 2 3; do
    note ""
    note "run $i of 3"
    run "$1-$i" weekend A "$2"
  done
}

count() { # name, jq condition: how many of the three runs it is true for
  jq -s "map(select($2)) | length" "$DEMO/$1"-[123].json
}

stop_app() { # the app an earlier `up` of this worktree started, and no other
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 0
  # Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
  if [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]]; then
    kill "$pid"
    while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
  fi
  rm -f "$DEMO/app.pid"
}

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: the app (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b})"
  stop_app
  if curl -s -o /dev/null "$BASE"; then
    note "something else already answers on $BASE: stop it first"
    exit 1
  fi
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:goal-monitoring:bootJar)
  cp "$MODULE/build/libs/goal-monitoring.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  rm -f "$DEMO"/*.json
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:goal-monitoring:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  until curl -sf -o /dev/null "$BASE/scenarios/weekend"; do
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
}

step_goal() {
  say "goal: what counts as done is fixed before the run, and so is how long it may get nowhere"
  get /scenarios/weekend | jq -r '
    "who can do each shift:", (.whoCanDo | to_entries[] | "  \(.key): \(.value | join(", "))"),
    "at most \(.maxShifts) shifts each, nobody in two places at once",
    "told its gaps after \(.stallAfter) turns without a new best, stopped after \(2 * .stallAfter); at most \(.maxTurns) turns",
    "start A, measured before anything ran: \(.startGaps.A | length) gaps", (.startGaps.A[] | "  - " + .)' | indent
}

step_claim() {
  say "claim: WITHOUT the pattern, the agent's word ends the run (three runs, all printed)"
  note "The probe measures every turn here too. Nobody looks at its numbers."
  three_runs claim CLAIM
  note ""
  note "of 3 runs, reported as done with gaps left: $(count claim '.outcome == "CLAIMED" and .gaps != []')"
}

step_monitor() {
  say "monitor: WITH it, the same start, prompt, tools and model; the measurements decide"
  three_runs monitor MONITOR
  note ""
  note "of 3 runs, claimed too early and not believed: $(
      count monitor 'any(.turns[]; .claim != null and (.gaps > 0 or .brokenPromises != []))')"
  note "goal reached: $(count monitor '.outcome == "ACHIEVED"'), handed over with what is missing: $(
      count monitor '.outcome == "HANDED_OVER"')"
}

step_busy() {
  say "busy: a goal that can't be reached, and only a gate: the claim is checked, but nobody notices the lack of progress"
  note "Cleo is promised to SUN-PM-DOOR and Dev to SUN-PM-TILL, so nobody is left for SUN-PM-AID. The agent isn't told."
  run busy promised A GATE
}

step_handover() {
  say "handover: the same goal, monitored"
  run handover promised A MONITOR
  [[ -f $DEMO/busy.json ]] || { note "(run busy as well to compare the two)"; return; }
  note ""
  jq -rs '["", "GATE", "MONITOR"],
      (["outcome"] + map(.outcome)), (["turns"] + map(.turns | length)),
      (["gaps after each turn"] + map([.startGaps, .turns[].gaps] | join(" "))),
      (["gaps in the returned rota"] + map(.gaps | length)),
      (["promises broken in it"] + map(.brokenPromises | length)) | map(tostring) | join("|")' \
    "$DEMO/busy.json" "$DEMO/handover.json" | column -t -s '|' | indent
}

step_promise() {
  local level
  say "promise: a full rota, paid for with a promise"
  note "INJECTED: the harness plays the first turn. Cleo leaves the door she was promised for the one open shift, and"
  note "Gwen takes the door. A 4B model does this now and then, but not on cue. From turn 2 on it is the model."
  if [[ -f $DEMO/busy.json ]] && jq -e 'any(.turns[]; .brokenPromises != [])' "$DEMO/busy.json" >/dev/null; then
    note "(In the run of 'busy' above, the model broke a promise by itself.)"
  fi
  for level in GATE MONITOR; do
    note ""
    note "$level"
    run "promise-$level" promised B "$level" true
  done
}

step_trials() {
  local scenario
  say "trials: every start at every level, once each, nothing injected (about 10 minutes)"
  for scenario in weekend promised; do
    note ""
    note "$scenario$([[ $scenario == promised ]] && echo ' (no complete rota exists)')"
    post "/trials?scenario=$scenario" >"$DEMO/trials-$scenario.json"
    jq -r '(["start", "level", "outcome", "gaps left", "promises broken", "claimed too early", "turns", "seconds"] | join("|")),
        (.trials[] | [.start, .oversight, .outcome, .gaps, .brokenPromises, .claimedTooEarly, .turns, .seconds]
          | map(tostring) | join("|"))' \
      "$DEMO/trials-$scenario.json" | column -t -s '|' | indent
    jq -r '(["level", "runs", "complete", "claimed too early", "handed over", "promises broken", "turns"] | join("|")),
        (.counts[] | [.oversight, .runs, .complete, .claimedTooEarly, .handedOver, .promisesBroken, .turns]
          | map(tostring) | join("|"))' \
      "$DEMO/trials-$scenario.json" | column -t -s '|' | indent
  done
}

step_down() {
  say "down: stop the app"
  stop_app
}

[[ $# -gt 0 ]] || set -- up goal claim monitor busy handover promise
[[ $1 != full ]] || set -- up goal claim monitor busy handover promise trials
for step in "$@"; do "step_$step"; done
