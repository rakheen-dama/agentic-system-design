#!/usr/bin/env bash
# A2A, end to end: Wren Street Hall (an application, no model) orders lunch from Copperpan Kitchen (an agent of another
# organisation). It is also the video's outline: the line drops before the first answer arrives, and the lunch the
# kitchen calls "completed" isn't the one that was ordered. First without the pattern, then with it.
#
#   ollama serve                                        # native on macOS (CLAUDE.md), in a terminal of its own
#   ollama pull qwen3.5:4b
#   agentic-patterns/a2a/demo.sh                        # every step, in order
#   agentic-patterns/a2a/demo.sh up trusting once       # or name the steps
#
# Steps: up trusting once midway refused stranger deadline restart
#        (and `down`, never run by default: it stops both apps).
# `up` always builds this worktree's code and starts it twice, from one copy of its jar; the logs are in build/demo.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow partner

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
DESK=http://127.0.0.1:8113
CATERER=http://127.0.0.1:8114
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

FRIDAY_12='{"date": "2027-03-12", "guests": 40, "vegans": 6, "noNuts": true}'
FRIDAY_19='{"date": "2027-03-19", "guests": 25, "vegans": 4, "noNuts": false}'

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
office() { curl -sS --fail-with-body -H 'authorization: Bearer dev-kitchen-staff' "$CATERER$1" "${@:2}"; } # staff only
reset()  { office /demo/reset -X POST; }

withdraw() { # requests: the hall's token stops working after that many more
  office "/demo/withdraw?caller=wren-street&after=$1" -X POST
}

order() { # order [extra JSON fields]: prints the desk's answer as JSON
  local extra=${2:-'{}'}
  jq -n --argjson order "$1" --argjson extra "$extra" '{order: $order} + $extra' |
    curl -sS --fail-with-body -X POST "$DESK/lunches" -H 'content-type: application/json' -d @-
}

show() { # an answer of the desk: what the customer reads, then what the desk did
  jq -r '"answer: \(.kind)  (\(.sends) sent)", "        \(.text)"' <<<"$1" | indent
  curl -sS --fail-with-body "$DESK/runs/$(jq -r .runId <<<"$1")" | jq -r -f "$MODULE/trace.jq" | indent
}

lunch() { # order [extra JSON fields]
  local answer
  note "order: $1   ${2:-}"
  answer=$(order "$@")
  show "$answer"
}

kitchen() { # what really happened there; the desk never sees this
  office /back-office | jq -r '
    "kitchen: \(.tasks | length) task(s), \(.holds | length) place(s) held",
    (.tasks[] | "  task \(.id[0:8])  \(.state), \(.modelCalls) model calls"),
    (.holds[] | "  \(.id)  \(.date), \(.guests) guests, for task \(.taskId[0:8])")' | indent
}

wait_for_kitchen() { # until it has finished whatever it was doing, three minutes at most
  local tries=360
  until office /back-office |
    jq -e '.tasks | length > 0 and all(.state | IN("COMPLETED", "FAILED", "REJECTED", "CANCELED"))' >/dev/null
  do
    ((--tries)) || { note "the kitchen didn't finish in three minutes:"; kitchen; exit 1; }
    sleep 0.5
  done
}

running() { # house: the pid of the app an earlier `up` of this worktree started, if it is still that app
  local pid; pid=$(cat "$DEMO/$1.pid" 2>/dev/null) || return 1
  # Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
  [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar --spring.profiles.active=$1" ]] && echo "$pid"
}

stop_house() { # house [signal]
  local pid
  if pid=$(running "$1"); then
    kill "${2:--TERM}" "$pid"
    while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
  fi
  rm -f "$DEMO/$1.pid"
}

start_house() { # house, a URL that answers when it is ready
  local java; java=$(cat "$DEMO/java")
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama nohup "$java" -jar "$DEMO/app.jar" --spring.profiles.active="$1" \
     >>"$1.log" 2>&1 </dev/null &
   echo $! >"$1.pid")
  until curl -s -o /dev/null "$2"; do
    kill -0 "$(cat "$DEMO/$1.pid")" 2>/dev/null || { tail -5 "$DEMO/$1.log"; exit 1; }
    sleep 0.3
  done
}

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: two organisations (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b} at the kitchen)"
  stop_house desk
  stop_house caterer
  local url
  for url in "$DESK" "$CATERER"; do
    if curl -s -o /dev/null "$url"; then
      note "something else already answers on $url: stop it first"
      exit 1
    fi
  done
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:a2a:bootJar)
  cp "$MODULE/build/libs/a2a.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:a2a:printJavaLauncher) >"$DEMO/java"
  rm -f "$DEMO"/*.log
  start_house caterer "$CATERER/.well-known/agent-card.json"
  start_house desk "$DESK"
  note "two JVMs: the hall on $DESK, the kitchen on $CATERER. All the hall can know about the kitchen is its card:"
  curl -sS --fail-with-body "$CATERER/.well-known/agent-card.json" | jq -r '
    "\(.name): \(.description)",
    "skill:     \(.skills[0].id)",
    "endpoint:  \(.supportedInterfaces[0] | "\(.protocolBinding) at \(.url), protocol \(.protocolVersion)")",
    "extension: \(.capabilities.extensions[0] | "\(.uri)\n           \(.description)")"' | indent
  note "The tokens are development values: dev-wren-street for the hall, dev-marsh-lane for a neighbour,"
  note "and dev-kitchen-staff for the kitchen's own back office, which only this script uses."
}

step_trusting() {
  say "trusting: WITHOUT the pattern. The line drops before the first event, and the desk tries again"
  reset
  lunch "$FRIDAY_12" '{"trusting": true, "drop": "BEFORE_FIRST_EVENT"}'
  wait_for_kitchen
  kitchen
}

step_once() {
  say "once: WITH it, the same order and the same lost line. The same message goes out again, and the offer is checked"
  reset
  lunch "$FRIDAY_12" '{"drop": "BEFORE_FIRST_EVENT"}'
  kitchen
}

step_midway() {
  say "midway: the line drops after three events. The desk knows the task by now, so it subscribes and sends nothing"
  reset
  lunch "$FRIDAY_19" '{"drop": "MIDWAY"}'
  kitchen
}

step_refused() {
  say "refused: the answer is lost, and then the hall's token is refused"
  reset
  withdraw 1
  lunch "$FRIDAY_19" '{"drop": "BEFORE_FIRST_EVENT"}'
  wait_for_kitchen
  kitchen
  note ""
  note "The same refusal, before anything was sent:"
  reset
  withdraw 0
  lunch "$FRIDAY_19"
  kitchen
}

step_stranger() {
  say "stranger: Marsh Lane, another customer of the kitchen, has the id of the hall's task"
  reset
  local answer task id
  answer=$(order "$FRIDAY_19")
  task=$(jq -r .taskId <<<"$answer")
  note "the hall's task is $task ($(jq -r .kind <<<"$answer"))"
  for id in "$task" 00000000-0000-0000-0000-000000000000; do
    note "Marsh Lane asks for ${id:0:8}:"
    jq -n --arg id "$id" '{jsonrpc: "2.0", id: 1, method: "GetTask", params: {id: $id}}' |
      curl -sS --fail-with-body -X POST "$CATERER/a2a" -H 'content-type: application/json' \
        -H 'A2A-Version: 1.0' -H 'authorization: Bearer dev-marsh-lane' -d @- |
      jq -c '.error // .result' | indent
  done
}

step_deadline() {
  say "deadline: the desk has 3 seconds, and the kitchen needs at least 6"
  reset
  lunch "$FRIDAY_19" '{"limitSeconds": 3}'
  kitchen
}

step_restart() {
  say "restart: the kitchen is killed in the middle of the work, and comes back without its memory"
  reset
  note "order: $FRIDAY_19"
  order "$FRIDAY_19" >"$DEMO/restart.json" &
  local customer=$!
  local tries=600
  # The kitchen makes its first model call after two events (the task, and "Planning the starter") have gone to the
  # hall: by then the hall knows the task's id, and a kill can't make it send the order again.
  until office /back-office | jq -e '.tasks | length > 0 and .tasks[0].modelCalls > 0' >/dev/null; do
    ((--tries)) || { note "the kitchen has no task after a minute:"; kitchen; exit 1; }
    sleep 0.1
  done
  kitchen
  note "kill -9"
  stop_house caterer -KILL
  start_house caterer "$CATERER/.well-known/agent-card.json"
  wait "$customer"
  show "$(cat "$DEMO/restart.json")"
  kitchen
}

step_down() {
  say "down: stop both apps"
  stop_house desk
  stop_house caterer
}

[[ $# -gt 0 ]] || set -- up trusting once midway refused stranger deadline restart
for step in "$@"; do "step_$step"; done
