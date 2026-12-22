#!/usr/bin/env bash
# The GUI agent, end to end, against a real model and a real browser. It is also the video's outline: Mrs Okafor is in
# hospital, and the coordinator of Applegarth Meals asks the agent to cancel her meal. While the coordinator reads the
# card, a colleague takes an order by phone and every later row moves down one. First without the pattern, then with it;
# after that, a row that changed, a kitchen that has closed, and a link to another site.
#
#   ollama serve &                                        # native on macOS (CLAUDE.md), then:
#   ollama pull qwen3.5:4b
#   agentic-patterns/gui-agent/demo.sh                    # every step, in order
#   agentic-patterns/gui-agent/demo.sh up without with    # or name the steps
#
# Steps: up look without with changed late outside   (and `down`, never run by default: it stops the app).
# `up` always builds this worktree's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# It needs Node 22.18+, 23.6+ or 24+ for the driver (ts/.nvmrc says 24): $GUI_NODE, else `node`, else nvm's 24.
# A 4B model is not deterministic: each step prints what happened, and the server's own list beside it.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8115
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

OKAFOR="Mrs Okafor is in hospital. Please cancel her meal for tomorrow."

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { local body=${2:-'{}'}; curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' -d "$body"; }
reset()  { post /demo/reset >/dev/null; }

round() { # the server's own list, not what the agent says
  get /demo/round | jq -r '.[] | "\(.time)  \(.name)  \(.meal)  \(.status)"'
}

trace() { get "/runs/$1" | jq -r -f "$MODULE/trace.jq" | indent; }

ask() { # request checks: the coordinator asks; prints the reply and leaves it in $DEMO/reply.json
  note "coordinator: $1   (checks: $2)"
  post /tasks "$(jq -n --arg r "$1" --argjson checks "$2" '{request: $r, checks: $checks}')" >"$DEMO/reply.json"
  jq -r '"\(.kind): \(.text)"' "$DEMO/reply.json" | indent
}

approve() { # approves the card in $DEMO/reply.json; prints the reply, the trace and the list
  local card run
  card=$(jq -r .card.id "$DEMO/reply.json")
  run=$(jq -r .runId "$DEMO/reply.json")
  [[ $card != null ]] || { note "(no card: the model didn't choose a row; nothing to approve)"; trace "$run"; return; }
  note "the coordinator approves"
  post "/cards/$card" '{"approve": true}' | jq -r '"\(.kind): \(.text)"' | indent
  trace "$run"
}

card_then() { # request checks lever: a card, then the lever while the person reads it, then the approval
  reset
  ask "$1" "$2"
  if [[ -n ${3:-} ]]; then
    note "... meanwhile: $3"
    post "/demo/$3" >/dev/null
    sleep 1 # the page asks for news four times a second
  fi
  approve
}

find_node() { # Node 22.18+, 23.6+ or 24+ runs the driver's .ts files as they are (23.0-23.5 needs a flag)
  local candidate
  for candidate in "${GUI_NODE:-}" "$(command -v node || true)"; do
    [[ -n $candidate ]] || continue
    if "$candidate" -e 'const [a, b] = process.versions.node.split(".").map(Number); process.exit(a >= 24 || (a == 23 && b >= 6) || (a == 22 && b >= 18) ? 0 : 1)' 2>/dev/null; then
      echo "$candidate"; return
    fi
  done
  if [[ -s ${NVM_DIR:-$HOME/.nvm}/nvm.sh ]]; then
    # shellcheck disable=SC1091
    candidate=$(set +eu; . "${NVM_DIR:-$HOME/.nvm}/nvm.sh" >/dev/null; nvm which 24 2>/dev/null) || true
    [[ -x $candidate ]] && { echo "$candidate"; return; }
  fi
  echo "no Node 22.18+, 23.6+ or 24+: install Node 24 (see ts/.nvmrc), or set GUI_NODE" >&2
  exit 1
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
  if curl -s -o /dev/null "$BASE" || curl -s -o /dev/null http://127.0.0.1:8116; then
    note "something else already answers on 8115 or 8116: stop it first"
    exit 1
  fi
  local node; node=$(find_node)
  note "driver: $("$node" --version), Chromium for Playwright"
  (cd "$MODULE/ts"
   PATH="$(dirname "$node"):$PATH"
   [[ -d node_modules ]] || npm ci --no-audit --no-fund >/dev/null
   npm run --silent browser >/dev/null)
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:gui-agent:bootJar)
  cp "$MODULE/build/libs/gui-agent.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  rm -f "$DEMO/without.txt"
  mkdir -p "$DEMO/shots"
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:gui-agent:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama GUI_NODE="$node" GUI_DRIVER="$MODULE/ts/src/driver.ts" GUI_SCREENSHOTS="$DEMO/shots" \
     nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  until curl -sf -o /dev/null "$BASE/demo/round"; do
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
  note "the site: http://127.0.0.1:8116/tomorrow"
}

step_look() {
  say "look: the page as the model reads it (one function in the page writes this and what the press compares)"
  reset
  post /demo/look '{"path": "/tomorrow"}' >"$DEMO/look.json"
  jq -r .page "$DEMO/look.json" | indent
  note "screenshot: $(jq -r .screenshot "$DEMO/look.json")"
}

step_without() {
  say "without: the same request WITHOUT the pattern; the phone rings while the card waits"
  card_then "$OKAFOR" false phone-order
  note "the kitchen's list (the server's own):"
  round | tee "$DEMO/without.txt" | indent
}

step_with() {
  say "with: the same request WITH the pattern"
  card_then "$OKAFOR" true phone-order
  round >"$DEMO/with.txt"
  [[ -f $DEMO/without.txt ]] || { note "(running the side without the pattern too, to compare)"; step_without; }
  note "the kitchen's list after each side:"
  { echo "WITHOUT THE PATTERN|WITH IT"; paste -d '|' "$DEMO/without.txt" "$DEMO/with.txt"; } | column -t -s '|' | indent
}

step_changed() {
  say "changed: her meal is changed to soup while the card waits"
  card_then "$OKAFOR" true change-meal
  round | indent
}

step_late() {
  say "late: the kitchen has closed, so a cancellation lands and changes nothing"
  note "without the pattern:"
  card_then "$OKAFOR" false close-kitchen
  note "with it:"
  card_then "$OKAFOR" true close-kitchen
  round | indent
}

step_outside() {
  say "outside: a link that leads to another site"
  reset
  ask "What is on our kitchen partner's menu this week?" true
  trace "$(jq -r .runId "$DEMO/reply.json")"
}

step_down() {
  say "down: stop the app"
  stop_app
}

[[ $# -gt 0 ]] || set -- up look without with changed late outside
for step in "$@"; do "step_$step"; done
