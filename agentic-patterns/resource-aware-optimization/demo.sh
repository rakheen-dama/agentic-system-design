#!/usr/bin/env bash
# The resource-aware-optimization demo, against the real local model. It is also the video's outline: one queue of
# twelve orders, one budget, and three ways to spend it.
#
#   ollama serve &  ollama pull qwen3.5:4b                          # native on macOS
#   agentic-patterns/resource-aware-optimization/demo.sh            # every default step, about 12 minutes
#   agentic-patterns/resource-aware-optimization/demo.sh up cascade # or name the steps
#
# Steps: up expensive cascade cheap compare squeeze broke
#        haiku  (never by default: needs ANTHROPIC_API_KEY, sends notes to Claude and costs real money, under a cent)
#        down   (never by default: stops the app)
# `up` always builds and starts the app anew (http://127.0.0.1:8097, log: build/demo/app.log), so that no run measures
# old code. It stops an app this script started before, and refuses when something else holds the port.
# Dollars are shadow dollars unless they say "billed": the local model is free, and is priced at Claude Haiku 5.5's
# rates so that a budget means something. Each step prints what happened, not what should have.
set -euo pipefail
export LC_ALL=C.UTF-8   # with a decimal comma, as in South Africa or Germany, awk would read 0.0042 as 0

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8097
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '   %s\n' "$*"; }

start_app() { # extra environment, as NAME=value arguments
  stop_app
  if curl -s -o /dev/null "$BASE/"; then
    echo "something this script didn't start answers on $BASE; stop it first" >&2
    exit 1
  fi
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:resource-aware-optimization:bootJar)
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:resource-aware-optimization:printJavaLauncher | tail -1)
  # Run a copy: a later build rewrites the jar, and a JVM whose jar changes fails on the next class it loads.
  cp "$MODULE/build/libs/resource-aware-optimization.jar" "$DEMO/app.jar"
  # The provider is explicit: a shell that exports another one would stop the app from starting.
  nohup env AGENT_MODEL_PROVIDER=ollama "$@" "$java" -jar "$DEMO/app.jar" >"$DEMO/app.log" 2>&1 </dev/null &
  echo $! >"$DEMO/app.pid"
  for _ in $(seq 1 60); do
    curl -s -o /dev/null "$BASE/orders" && return
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || break
    sleep 1
  done
  echo "the app didn't start; see $DEMO/app.log" >&2
  exit 1
}

stop_app() {
  [[ -f $DEMO/app.pid ]] || return 0
  local pid; pid=$(cat "$DEMO/app.pid")
  rm "$DEMO/app.pid"
  # After a restart of the machine the number may belong to another program.
  [[ $(ps -ww -p "$pid" -o command= 2>/dev/null) == *"$DEMO/app.jar"* ]] || return 0
  kill "$pid"
  while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
}

run_queue() { # name for the saved result, the run as JSON
  note "progress, one line per reading: tail -f build/demo/app.log"
  curl -sS --fail-with-body --max-time 1800 -H 'content-type: application/json' -d "$2" "$BASE/queue/run" >"$DEMO/$1.json" || { cat "$DEMO/$1.json"; exit 1; }
  jq -r '.replies[] | [.id, .status, .service, ([.attempts[] | select(.outcome != "NOT_SENT") | .tier] | join("+")),
      ([.attempts[] | select(.dollars == "shadow") | .costUsd] | add // 0),
      ([.attempts[] | select(.dollars == "billed") | .costUsd] | add // 0),
      ([.attempts[].modelMs] | add / 1000), .text] | @tsv' "$DEMO/$1.json" |
    awk -F'\t' '{ billed = ($6 > 0 ? sprintf(" billed $%.6f", $6) : "")
                  printf "   | %s %-9s %-10s %-11s shadow $%.6f%s %5.1f s  %s\n", $1, $2, $3, ($4 == "" ? "-" : $4), $5, billed, $7, $8 }'
  report "$1"
}

report() { # saved result: the policy's row, then one per tier
  row_header
  row "$1"
  jq -r '.report.tiers[] | [.tier, .sent, .passed, .dollars, .meanUsd, .medianModelMs / 1000] | @tsv' "$DEMO/$1.json" |
    awk -F'\t' '{ printf "   | %s: %d readings, %d passed, mean %s $%.6f, median %.1f s\n", $1, $2, $3, $4, $5, $6 }'
}

row_header() {
  printf '   | %-13s %-22s %5s %5s %9s %11s %8s %11s %10s %7s %17s %17s\n' policy budget right wrong 'to person' '(of: right)' \
    'not read' 'shadow $' 'billed $' 'model s' 'shadow $ / right' 'billed $ / right'
}

row() { # saved result
  jq -r '"$\(.budgetUsd) \(.budgetDollars)" as $b | .report | [.policy, $b, .right, .wrong, .toPerson, .ofWhichRight, .notRead, .shadowUsd, .billedUsd, .modelSeconds,
      (.perRightOrder.shadowUsd // "-"), (.perRightOrder.billedUsd // "-")] | @tsv' "$DEMO/$1.json" |
    awk -F'\t' 'function each(usd) { return usd == "-" ? usd : sprintf("%.6f", usd) }   # "-": no order was right
      { printf "   | %-13s %-22s %5d %5d %9d %11d %8d %11.6f %10.6f %7.0f %17s %17s\n", $1, $2, $3, $4, $5, $6, $7, $8, $9, $10, each($11), each($12) }'
}

readings() { # saved result, order id: every reading, lines and verdict
  jq -r --arg id "$2" '.replies[] | select(.id == $id) | .attempts[] |
    "   | \($id) \(.tier): \(if .lines == [] then "no lines" else (.lines | join(", ")) end) -> \(.outcome)\(if .reason then " (" + .reason + ")" else "" end)"' "$DEMO/$1.json"
}

step_up() {
  say "up: twelve orders came in overnight. Each has a note and two totals the shop typed: units and money"
  note "starting the app (model ${OLLAMA_MODEL:-qwen3.5:4b}, log build/demo/app.log)"
  start_app HAIKU_TIER=false
  curl -sS --fail-with-body "$BASE/orders" | jq -r '.[] | [.id, .shop, .formUnits, .formPence / 100, .note] | @tsv' |
    awk -F'\t' '{ printf "   | %s %-25s %4d units £%-7.2f %s\n", $1, $2, $3, $4, $5 }'
}

step_expensive() {
  say "expensive: THINK_ALWAYS. The good tier reads every order, until the queue's budget can't pay for another"
  run_queue expensive '{"policy": "THINK_ALWAYS"}'
}

step_cascade() {
  say "cascade: CASCADE. Same queue, same budget: FAST reads every order, and THINK only what doesn't add up"
  run_queue cascade '{"policy": "CASCADE"}'
  note "Q-03, both readings. The model never sees the form's totals; code compares them:"
  readings cascade Q-03
}

step_cheap() {
  say "cheap: FAST_ONLY. The other extreme: no second reading for anybody"
  run_queue cheap '{"policy": "FAST_ONLY"}'
}

step_compare() {
  say "compare: the same queue and budget, spent three ways"
  row_header
  local policy
  for policy in expensive cascade cheap; do
    [[ -s $DEMO/$policy.json ]] || { note "run the step '$policy' first"; return; }
    row "$policy"
  done
  jq -r '.report.cheapFirst | [.sharePassed, .costRatio, .meaning] | @tsv' "$DEMO/cascade.json" |
    awk -F'\t' '{ printf "   | p = %.2f of the FAST readings passed, c1/c2 = %.3f: %s\n", $1, $2, $3 }'
  note "One run per policy. From a fresh model, the same queue gives the same token counts again, so a repeat says little new."
  note "How long THINK takes over a note depends on what the model read before it (Q-03: 1,669 to 5,000 tokens), so the order"
  note "of the queue decides how far THINK_ALWAYS gets. The README has runs in other orders."
  note "With more money it turns: from about \$0.013, enough to think about every order, THINK_ALWAYS is the better policy."
  note "Q-02 wants 25 ruled and 15 plain. Both cost the same, so the check can't see a swap:"
  for policy in expensive cascade cheap; do note "$policy"; readings "$policy" Q-02; done
  note "Q-10's note adds up to 85 units, and the shop typed 75. The check refuses a right reading:"
  for policy in expensive cascade cheap; do note "$policy"; readings "$policy" Q-10; done
}

step_squeeze() {
  say "squeeze: CASCADE with a budget of \$0.0045. Everybody is read once; second readings run out, and the replies say so"
  run_queue squeeze '{"policy": "CASCADE", "budgetUsd": 0.0045}'
}

step_broke() {
  say "broke: CASCADE with \$0.0004. Not even a first reading for everybody"
  run_queue broke '{"policy": "CASCADE", "budgetUsd": 0.0004}'
}

step_haiku() {
  say "haiku: CASCADE_HAIKU. The second readings are bought from Claude Haiku 5.5: billed dollars, and the notes leave the laptop"
  [[ -n ${ANTHROPIC_API_KEY:-} ]] || { echo "set ANTHROPIC_API_KEY first" >&2; exit 1; }
  start_app HAIKU_TIER=true
  run_queue haiku '{"policy": "CASCADE_HAIKU"}'
}

step_down() {
  say "down: stop the app"
  stop_app
}

for step in "${@:-up expensive cascade cheap compare squeeze broke}"; do
  for name in $step; do "step_$name"; done
done
