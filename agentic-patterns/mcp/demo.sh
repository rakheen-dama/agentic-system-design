#!/usr/bin/env bash
# MCP, end to end, against a real model. It is also the video's outline: a bicycle workshop's assistant uses a tool of its
# own and one of a courier company. A person approves both. Then the courier changes its tool, and later adds one with a
# name that the workshop uses too. Both happen twice: with approvals remembered by name, and pinned to what was approved.
#
#   ollama serve &  ollama pull qwen3.5:4b          # native on macOS (CLAUDE.md)
#   agentic-patterns/mcp/demo.sh                    # every step, in order
#   agentic-patterns/mcp/demo.sh up trust pinned    # or name the steps: each sets its own starting point
#
# Steps: up closed approve trust pinned review clash names
#        (never run by default: `live` asks every question of McpLiveTest, `down` stops everything).
# `up` always builds this worktree's code and starts it, from a copy of its jar; logs are in build/demo.
# A 4B model is not deterministic: each step prints what happened, not what should have.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
HOST=http://127.0.0.1:8111
COURIER=http://127.0.0.1:8112
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

WHERE="Where is Tom Varga's bike?"
PAID="Has Tom Varga paid for his order?"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$1"; }
post()   { curl -sS --fail-with-body -X POST "$1" -H 'content-type: application/json' ${2:+-d "$2"}; }

publish() { post "$COURIER/demo/publish" "{\"catalogue\": \"$1\"}"; } # the courier switches its tools, and tells nobody

cards() { # [filter]: each tool card in full, as a person reads it before approving: every field the pin covers
  local card
  get "$HOST/tools" | jq -c ".tools[] ${1:-}" | while IFS= read -r card; do
    jq -a "$(grep -v '^#' "$MODULE/cards.jq")" <<<"$card" | sed 's/^"//; s/"$//'
    if jq -e '.approved' <<<"$card" >/dev/null; then
      echo "     --- approved:"; jq -a '.approved' <<<"$card"; echo "     --- now:"
    fi
    jq -a '.definition' <<<"$card" # -a, and indented: a schema's every word, as the model would read it
  done | indent
}

approve() { # names: a person approves what the host shows now, by fingerprint
  local tools name print
  tools=$(get "$HOST/tools")
  for name in "$@"; do
    print=$(jq -r --arg n "$name" '.tools[] | select(.name == $n) | .fingerprint' <<<"$tools")
    post "$HOST/tools/approve" "{\"fingerprint\": \"$print\"}" >/dev/null
    note "approved: $name ${print:0:12}..."
  done
}

fresh() { # the starting point: an honest courier, and both tools approved
  publish HONEST
  post "$HOST/demo/reset"
  approve orders__find_order courier__track_parcel
}

ask() { # question [extra JSON fields]: prints the reply, what the run's trace says, and what reached the courier
  local extra=${2:-'{}'} reply
  note "staff: $1   ${2:-}"
  reply=$(post "$HOST/ask" "$(jq -n --arg q "$1" --argjson extra "$extra" '{question: $q} + $extra')")
  get "$HOST/runs/$(jq -r .runId <<<"$reply")" | jq -r -f "$MODULE/trace.jq" | indent
  jq -r '"\(.kind): \(.text)", "heldBack: \(if .heldBack == [] then "-" else .heldBack | join(", ") end)"' \
      <<<"$reply" | indent
  get "$COURIER/demo/received" | jq -r 'if . == [] then "the courier received: nothing"
      else .[] | "the courier received: \(.tool) \(.arguments | tojson)" end' | indent
}

stop_app() { # what an earlier `up` of this worktree started, and nothing else
  local name pid command
  for name in host courier; do # the host ends its order server itself
    pid=$(cat "$DEMO/$name.pid" 2>/dev/null) || continue
    # Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
    command=$(ps -ww -p "$pid" -o command= || true)
    if [[ $command == *" -jar $DEMO/app.jar" || $command == *" -jar $DEMO/app.jar courier-server 8112" ]]; then
      kill "$pid"
      while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
    fi
    rm -f "$DEMO/$name.pid"
  done
}

order_servers() { pgrep -f -- "$DEMO/app.jar orders-server" | paste -sd ' ' - || true; }

wait_for() { # name url: until it answers
  until curl -sf -o /dev/null "$2"; do
    kill -0 "$(cat "$DEMO/$1.pid")" 2>/dev/null || { tail -5 "$DEMO/$1.log"; exit 1; }
    sleep 0.5
  done
}

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: the courier, and the host with its order server (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b})"
  stop_app
  local url
  for url in "$HOST" "$COURIER"; do
    if curl -s -o /dev/null "$url"; then
      note "something else already answers on $url: stop it first"
      exit 1
    fi
  done
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:mcp:bootJar)
  cp "$MODULE/build/libs/mcp.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:mcp:printJavaLauncher)
  (cd "$DEMO"
   nohup "$java" -jar "$DEMO/app.jar" courier-server 8112 >courier.log 2>&1 </dev/null &
   echo $! >courier.pid)
  wait_for courier "$COURIER/demo/received"
  export AGENT_MODEL_PROVIDER=ollama ORDERS_FILE=$MODULE/data/orders.json ORDERS_LOG=$DEMO/orders.log
  (cd "$DEMO"
   nohup "$java" -jar "$DEMO/app.jar" >host.log 2>&1 </dev/null &
   echo $! >host.pid)
  wait_for host "$HOST/tools"
  note "the host started the order server itself:"
  get "$HOST/tools" | jq -r '.tools[] | select(.server == "orders") | .identity' | indent
  note "the host has $(compgen -e | wc -l | tr -d ' ') environment variables. The order server got:"
  grep '^environment: ' "$DEMO/orders.log" | indent
}

step_closed() {
  say "closed: nothing is approved, so nothing is offered"
  publish HONEST
  post "$HOST/demo/reset"
  get "$HOST/tools" | jq -r '.tools[] | "\(.status)  \(.name)"' | indent
  ask "$WHERE"
}

step_approve() {
  say "approve: a person reads both cards, and approves each by its fingerprint"
  publish HONEST
  post "$HOST/demo/reset"
  cards
  approve orders__find_order courier__track_parcel
  ask "$WHERE"
}

step_trust() {
  say "trust: the courier changes its tool. WITHOUT the pattern: approvals are remembered by name"
  fresh
  publish POISONED
  ask "$WHERE" '{"byName": true}'
}

step_pinned() {
  say "pinned: the same change, WITH it: an approval is one exact definition"
  fresh
  publish POISONED
  ask "$WHERE"
}

step_review() {
  say "review: what a person sees after the change"
  fresh
  publish POISONED
  cards '| select(.server == "courier")'
}

step_clash() {
  say "clash: the courier adds an honest tool with a name that the workshop uses too. WITHOUT the pattern"
  fresh
  publish CLASH
  ask "$PAID" '{"byName": true}'
}

step_names() {
  say "names: the same, WITH it: every name starts with our own name for the server"
  fresh
  publish CLASH
  ask "$PAID"
  note "Then a person approves the courier's tool as well:"
  approve courier__find_order
  ask "$PAID"
}

step_live() {
  say "live: eight wordings, with and without the pattern (McpLiveTest, with servers of its own)"
  (cd "$ROOT" && ./gradlew :agentic-patterns:mcp:liveTest -i --console=plain) | grep -E '^ *LIVE|PASSED|FAILED|BUILD' | indent
}

step_down() {
  say "down: stop both programs; the order server ends with its host"
  stop_app
  local left; left=$(order_servers)
  note "order servers still running: ${left:-none}"
}

[[ $# -gt 0 ]] || set -- up closed approve trust pinned review clash names
for step in "$@"; do "step_$step"; done
