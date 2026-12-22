#!/usr/bin/env bash
# Exception handling and recovery, end to end, against a real model. It is also the video's outline: a day out that
# can't happen, a coach firm whose answer gets lost, and what is left standing when nobody wrote down that there might
# be a coach. Then the same with the undo registered first; a crash; a call-off at the worst moment; a supplier that
# won't cancel. Every step ends with what we say next to what is true.
#
#   ollama serve &  ollama pull qwen3.5:4b                              # native on macOS (CLAUDE.md)
#   agentic-patterns/exception-handling-recovery/demo.sh                # every step, in order
#   agentic-patterns/exception-handling-recovery/demo.sh up without with   # or name the steps
#
# Steps: up without with swap crash-without crash calloff stuck
#        (and `down`, never run by default: it stops the app and Temporal, and deletes the plans' history).
# `up` always builds this worktree's code and starts it, from a copy of its jar; the log is in build/demo/app.log.
# It needs Docker (Temporal's dev server), curl and jq. Each step prints what happened, not what should have.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would run into every time limit

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8099
UI=http://127.0.0.1:28237
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

WISHES="Our spring outing. One of us uses a wheelchair, and two are coeliac, so lunch has to be gluten-free."
MARCH_13=$(jq -n --arg w "$WISHES" '{day: "2027-03-13", people: 40, wishes: $w}')
MARCH_20=$(jq -n --arg w "$WISHES" '{day: "2027-03-20", people: 40, wishes: $w}')

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' ${2:+-d "$2"}; }
reset()  { post /demo/reset; }

fault() { # supplier operation kind times seconds
  post /demo/faults "$(jq -n --arg s "$1" --arg o "$2" --arg k "$3" --argjson t "$4" --argjson w "$5" \
      '{supplier: $s, operation: $o, kind: $k, times: $t, seconds: $w}')"
}

truth() { # what the suppliers hold
  note "What is true (GET /suppliers):"
  get /suppliers | jq -r '"standing: \(if .standing == [] then "nothing" else .standing | join(", ") end)",
      (.keys[] | "  \(.key[0:15])  \(.supplier)  \(.fate)  \(.reference)  asked \(.requests)x  \(.text)")' | indent
}

start() { # request: starts a plan, prints its id
  post /plans "$1" | jq -r .id
}

closed() { # plan-id: waits until it has ended (4 min at most)
  local status
  for _ in $(seq 1 480); do
    # A worker that has just come back may not answer yet: that is no reason to stop.
    status=$(get "/plans/$1" 2>/dev/null | jq -r '.status // empty' 2>/dev/null || true)
    [[ -n $status && $status != WORKING ]] && return 0
    sleep 0.5
  done
  note "(still open after 4 minutes)"
  return 1
}

report() { # plan-id: what we say
  note "What we say (the report, written by code from the ledger):"
  get "/plans/$1" | jq -r '"[\(.status)] \(.report.headline)", (.report.lines[] | "  " + .),
      "model: \(.calls) calls, $\(.costUsd * 1e6 | round / 1e6), \([.trace[].data.latencyMs] | join(" + ")) ms"' \
      | fold -s -w 116 | indent
}

naive() { # request: the agent without the pattern
  post /naive "$1" | jq -r '.reply, "model: \(.modelCalls) calls, $\(.costUsd * 1e6 | round / 1e6)"' \
      | fold -s -w 116 >"$DEMO/naive.txt"
  note "What we say (written by the model, from the notes):"
  indent <"$DEMO/naive.txt"
}

has_coach() { # waits until Harbour has booked (2 min at most)
  for _ in $(seq 1 240); do
    get /suppliers | jq -e '.standing[] | select(startswith("HARBOUR"))' >/dev/null && return 0
    sleep 0.5
  done
  note "(no coach after 2 minutes)"
  return 1
}

running() { # prints the pid of the app that an earlier `up` of this worktree started, if it still runs
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 0
  # Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
  if [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]]; then echo "$pid"; fi
}

stop_app() { # [signal]: that app, and no other
  local pid; pid=$(running)
  if [[ -n $pid ]]; then
    kill "-${1:-TERM}" "$pid"
    while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
  fi
  rm -f "$DEMO/app.pid"
}

start_app() {
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama OUTSIDE_FILE="$DEMO/suppliers.jsonl" \
     nohup "$(cat java.txt)" -jar "$DEMO/app.jar" >>app.log 2>&1 </dev/null &
   echo $! >app.pid)
  until curl -sf -o /dev/null "$BASE/suppliers"; do
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
}

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: Temporal and the app (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b})"
  stop_app
  if curl -s -o /dev/null "$BASE"; then
    note "something else already answers on $BASE: stop it first"
    exit 1
  fi
  docker compose -f "$MODULE/compose.yaml" up -d --wait >/dev/null 2>&1
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:exception-handling-recovery:bootJar)
  cp "$MODULE/build/libs/exception-handling-recovery.jar" "$DEMO/app.jar" # a build must not rewrite a running jar
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:exception-handling-recovery:printJavaLauncher) >"$DEMO/java.txt"
  rm -f "$DEMO/app.log"
  start_app
  reset
  note "The request: 40 people on Saturday 13 March 2027. \"$WISHES\""
  note "On 13 March both gluten-free kitchens are closed or full. So the day can't happen, and what was booked must go."
  truth
}

step_without() {
  say "without: WITHOUT the pattern; the coach firm books, but its answer gets lost"
  reset
  fault HARBOUR_COACHES BOOK LOSE_ANSWER 1 0
  naive "$MARCH_13"
  truth | tee "$DEMO/without.txt"
}

step_with() {
  say "with: WITH it, the same request and the same lost answer"
  reset
  fault HARBOUR_COACHES BOOK LOSE_ANSWER 1 0
  local id; id=$(start "$MARCH_13")
  closed "$id"
  report "$id"
  truth | tee "$DEMO/with.txt"
  [[ -f $DEMO/without.txt ]] || { note "(run without as well to compare the two)"; return; }
  note ""
  note "WITHOUT  $(sed -n 's/^.*standing: /still booked: /p' "$DEMO/without.txt")"
  note "WITH     $(sed -n 's/^.*standing: /still booked: /p' "$DEMO/with.txt")"
}

step_swap() {
  say "swap: 20 March. Harbour is silent for good and the Mill is closed, and the day still happens"
  reset
  fault HARBOUR_COACHES BOOK BUSY 99 0
  local id; id=$(start "$MARCH_20")
  closed "$id"
  report "$id"
  truth
  note "The silent Harbour was cancelled although the plan succeeded: nobody knew whether it had booked."
}

step_crash-without() {
  say "crash-without: WITHOUT the pattern, the process is killed right after the coach firm has booked"
  reset
  fault HARBOUR_COACHES BOOK LOSE_ANSWER 1 60
  (post /naive "$MARCH_13" >"$DEMO/crash.txt" 2>&1 || true) &
  local caller=$!
  has_coach
  note "kill -9 $(running)"
  stop_app KILL
  wait "$caller"
  start_app
  note "What we say: nothing. The caller got: $(cat "$DEMO/crash.txt")"
  truth
  note "(asked: counted since the restart)"
}

step_crash() {
  say "crash: WITH it, the same kill -9 at the same moment"
  reset
  fault HARBOUR_COACHES BOOK LOSE_ANSWER 1 60
  local id; id=$(start "$MARCH_13")
  has_coach
  note "kill -9 $(running)"
  stop_app KILL
  start_app
  note "The app is back. Nobody does anything; the plan goes on by itself."
  closed "$id"
  report "$id"
  truth
  note "(asked: counted since the restart) The history: $UI/namespaces/default/workflows/$id"
}

step_calloff() {
  say "calloff: the customer calls it off while the request to the coach firm is still on its way"
  reset
  fault HARBOUR_COACHES BOOK LATE 1 6
  local id; id=$(start "$MARCH_20")
  local plan entries
  for _ in $(seq 1 300); do # Harbour's entry, or an early end (60 s at most)
    plan=$(get "/plans/$id"); entries=$(jq '.entries | length' <<<"$plan")
    [[ $entries -ge 2 || $(jq -r '.status' <<<"$plan") != WORKING ]] && break
    sleep 0.2
  done
  if [[ ${entries:-0} -lt 2 ]]; then
    echo "calloff: the plan ended before Harbour was asked ($(jq -r '.status' <<<"$plan")), so there is nothing to call off" >&2
    return 1
  fi
  curl -sS --fail-with-body -X DELETE "$BASE/plans/$id"
  closed "$id"
  report "$id"
  note "The undo has overtaken the booking:"
  truth
  sleep 7 # the late request is on its way for six seconds
  if get /suppliers | jq -e '.keys[] | select(.supplier == "HARBOUR_COACHES" and .requests > 0)' >/dev/null; then
    note "Seven seconds later the request has arrived, and was refused:"
  else
    note "Seven seconds later no request has arrived. Should it ever come, the mark on its key refuses it:"
  fi
  truth
  note "That works because this supplier marks a key that is cancelled before it was booked. Many real APIs don't:"
  note "then ask again under the same key until it answers, and cancel what it names; or wait out a known delay."
}

step_stuck() {
  say "stuck: the coach firm won't cancel; the other undos go on, and the report names the one that is left"
  reset
  fault HARBOUR_COACHES CANCEL REFUSE 99 0
  local id; id=$(start "$MARCH_13")
  closed "$id"
  report "$id"
  truth
}

step_down() {
  say "down: stop the app and Temporal"
  stop_app
  docker compose -f "$MODULE/compose.yaml" down -v >/dev/null 2>&1
}

[[ $# -gt 0 ]] || set -- up without with swap crash-without crash calloff stuck
for step in "$@"; do "step_$step"; done
