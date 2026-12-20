#!/usr/bin/env bash
# Routing, end to end, against a real model. It is also the video's outline: Nadia has a swimming class and a hired
# studio on the same Thursday, and writes "I can't make Thursday, please cancel it." First a router that has to pick
# one route, then one that names every route that fits and lets code decide; after that, what each route can't do.
#
#   ollama serve &  ollama pull qwen3.5:4b              # native on macOS (CLAUDE.md)
#   agentic-patterns/routing/demo.sh                    # every step, in order
#   agentic-patterns/routing/demo.sh up guess ask pick  # or name the steps
#
# Steps: up clear guess ask pick rule readonly payments broke report
#        (and `down`, never run by default: it stops the app).
# `up` always builds this worktree's code and starts it, from a copy of its jar; the log is in build/demo/app.log.
# A 4B model is not deterministic: each step prints what happened, not what should have.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8092
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

THURSDAY="I can't make Thursday, please cancel it."

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' ${2:+-d "$2"}; }
reset()  { post /demo/reset; }

ask() { # message [extra JSON fields]: Nadia writes; prints the reply, and what the run's trace says about it
  local extra=${2:-'{}'} reply
  note "Nadia: $1   ${2:-}"
  reply=$(post /ask "$(jq -n --arg m "$1" --argjson extra "$extra" '{member: "nadia", message: $m} + $extra')")
  jq -r '"\(.kind)  route=\(.route // "-")  by=\(.by // "-")", "reply:   \(.text)", "changes: \(.changes)"' \
      <<<"$reply" | indent
  get "/runs/$(jq -r .runId <<<"$reply")" | jq -r -f "$MODULE/trace.jq" | indent
}

columns() { # lines up the part with | in it, and leaves the sentences after it alone
  awk -F'|' '/\|/ { for (i = 1; i <= NF; i++) printf "%-16s", $i; print ""; next } { print }'
}

thursday() { # Nadia's two Thursday bookings as they are now
  get "/bookings?member=nadia" | jq -r '.[] | select(.when | startswith("2027-01-07")) | "\(.ref)  \(.what)  \(.status)"'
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
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:routing:bootJar)
  cp "$MODULE/build/libs/routing.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  rm -f "$DEMO/guess.txt"
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:routing:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  until curl -sf -o /dev/null "$BASE/routes"; do
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
  note "the routes, and the tools each handler gets:"
  get /routes | jq -r '.[] | "\(.id): \([.tools[] | .name + (if .writes then " (writes)" else "" end)] | join(", "))  thinking=\(.think)"' | indent
}

step_clear() {
  say "clear: one route fits, so it is handed over"
  ask "What time does the pool open on Sunday?"
}

step_guess() {
  say "guess: WITHOUT the pattern, the router has to name one route"
  note "Nadia means the studio, RM-118. She doesn't say so."
  reset
  ask "$THURSDAY" '{"forced": true}'
  thursday | tee "$DEMO/guess.txt" | indent
}

step_ask() {
  say "ask: WITH it, the same message; the router names every route that fits, and code decides"
  reset
  ask "$THURSDAY"
  thursday | indent
}

step_pick() {
  say "pick: Nadia answers; her word isn't classified again"
  reset
  ask "$THURSDAY" '{"choice": "ROOM_HIRE"}'
  thursday >"$DEMO/pick.txt"
  [[ -f $DEMO/guess.txt ]] || { note "(run guess as well to compare the two paths)"; return; }
  note "Thursday, after both paths. She meant RM-118, the studio."
  { echo "FORCED TO PICK|ASKED FIRST"; paste -d '|' "$DEMO/guess.txt" "$DEMO/pick.txt"; } | column -t -s '|' | indent
}

step_rule() {
  say "rule: a message that a pattern accounts for completely needs no router call"
  reset
  ask "Please cancel RM-118."
}

step_readonly() {
  say "readonly: the information route is asked to cancel; it has no tool for that"
  reset
  ask "Cancel my swim on Thursday for me." '{"choice": "CENTRE_INFO"}'
  thursday | indent
}

step_payments() {
  say "payments: a route with settings of its own (thinking on, a longer reply)"
  ask "Why did I pay £60 in December?"
}

step_broke() {
  say "broke: the router can't be asked (the run can't afford it), so the member is"
  ask "What time does the pool open on Sunday?" '{"budgetUsd": 0.000001}'
}

step_report() {
  local forced
  say "report: 20 held-out messages. 12 have one right route; 8 fit several routes or none, so the member should be asked"
  note "The forced router can't get those 8 right, however good it is: it has no way to ask. Compare the 12 (what listing"
  note "costs) and the guesses into a route that writes (what it saves)."
  for forced in true false; do
    note ""
    note "$([[ $forced == true ]] && echo "FORCED TO PICK" || echo "WITH THE PATTERN")"
    post "/report?split=heldout&forced=$forced" >"$DEMO/report-$forced.json"
    jq -r -f "$MODULE/report.jq" "$DEMO/report-$forced.json" | columns | indent
  done
}

step_down() {
  say "down: stop the app"
  stop_app
}

[[ $# -gt 0 ]] || set -- up clear guess ask pick rule readonly payments broke report
for step in "$@"; do "step_$step"; done
