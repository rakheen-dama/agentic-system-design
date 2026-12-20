#!/usr/bin/env bash
# Planning, end to end, against a real model. It is also the video's outline: a customer reacted to nuts after eating a
# bar from batch B-12. The model plans a recall, and then the lab says that the nuts are in B-14. First a runner that
# carries the plan out to its end, then the desk, which drops it and asks for a new one.
#
#   ollama serve &  ollama pull qwen3.5:4b           # native on macOS (CLAUDE.md)
#   agentic-patterns/planning/demo.sh                # every step, in order
#   agentic-patterns/planning/demo.sh up plan blind  # or name the steps
#
# Steps: up plan blind replan broken queue stuck
#        (and `down`, never run by default: it stops the app). blind, replan and stuck use the plan from `plan`.
# The app runs from a copy of its jar; its log is in build/demo/app.log.
# Each step prints what happened, not what should have.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8095
DEMO=$MODULE/build/demo
mkdir -p "$DEMO"

RECALL="A customer had an allergic reaction to nuts after eating an Oat & Honey bar from batch B-12. We think nuts got into that batch. Put it on hold right away and get it back from the shops."
NEWSLETTER="URGENT!!! Which shops got batch B-07? It's for a slide in the summer newsletter."
HAZELNUT="Hazelnut in a B-12 bar, says a parent. Please deal with it." # not tuned on; chosen so that a refusal shows
SHIP_AGAIN="Batch B-09 has been on hold since last week and the cleaning is done now. If it's free of nuts, it can ship again."

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' ${2:+-d "$2"}; }
reset()  { post /demo/reset >/dev/null; }
fresh()  { # a job left open would get the next step's ticks; `replan` has nothing left to show then
  post "/desk/work?ticks=100" >/dev/null; reset; rm -f "$DEMO/job"
}

submit() { # request [extra JSON fields]: prints the new job's id
  local extra=${2:-'{}'}
  post /jobs "$(jq -n --arg r "$1" --argjson extra "$extra" '{request: $r} + $extra')" | jq -r .id
}

label() { # job
  get "/jobs/$1" | jq -r '"\(.id): \(.request)", "labels: \(.labels.urgency), \(.labels.impact)"' | indent
}

steps_table() { # reads a list of steps
  jq -r '(["STEP", "TOOL", "BATCH", "WAITS FOR", "COUNTS ON"], (.[] | [.id, .tool, .batch, (.after | join(" ") | if . == "" then "-" else . end), .expect])) | join("|")' \
    | column -t -s '|' | indent
}

tries() { # job [new]: every plan that was checked, who wrote it, and what code said; `new`: only after a step was done
  get "/runs/$(get "/jobs/$1" | jq -r .runId)" | jq -r --arg only "${2:-}" '
    (if $only == "new" then .trace[(.trace | map(.kind) | index("STEP") // 0):] else .trace end)[] |
    select(.kind == "PLAN").data |
    "plan checked: by \(.by), steps: \(.steps | map("\(.id) \(.tool) \(.batch)") | join(", "))",
    (if .problems == [] then "  accepted" else (.problems[] | "  refused: \(.)") end)' | indent
}

spent() { # job
  get "/runs/$(get "/jobs/$1" | jq -r .runId)" | jq -r '
    (.trace[] | select(.kind == "MODEL_CALL").data | if .outcome == "OK"
      then "\(.purpose) call: \(.inputTokens) tokens in (\(.cachedInputTokens) cached), \(.outputTokens) out, \(.latencyMs) ms (model \(.modelMs) ms)"
      else "\(.purpose) call: \(.outcome) \(.limit // .error)" end),
    "run: \(.totals.calls) model calls, $\(.totals.costUsd * 1e6 | round / 1e6) at the shadow price"' | indent
}

work() { # ticks: one line per tick, with every open job's score as label+waited
  post "/desk/work?ticks=$1" | jq -r '.[] |
    "tick \(.number)  \(.job)  \(.did)",
    (.refused[] | "         refused: \(join("; "))"),
    "         -> \(.then)   [\([.scores[] | "\(.job) \(.label)+\(.waited)"] | join(", "))]"' | indent
}

wrong() { # what is wrong in the factory, from a truth the desk never sees
  get /factory | jq -r '.wrong | if . == [] then "Nothing wrong." else .[] end'
}

factory() {
  get /factory | jq -r '(["BATCH", "ON HOLD", "SHOPS THAT GOT IT", "TOLD", "VANS"], (.batches[] | [.batch,
    (if .held then "yes" else "-" end), (.shops, .told, .vans | join(", ") | if . == "" then "-" else . end)])) | join("|")' \
    | column -t -s '|' | indent
  wrong | sed '/^Nothing/!s/^/wrong: /' | indent
}

blind() { # file with a list of steps
  post /blind "$(jq '{plan: .}' "$1")" | jq -r '.[] | "\(.step.id) \(.step.tool) \(.step.batch): \(.outcome). \(.text)"' | indent
}

need_plan() {
  [[ -s $DEMO/plan.json ]] || { note "there is no accepted plan to work with: run the step 'plan' first"; exit 1; }
}

answers() { # true unless nothing listens on the port
  local code=0
  curl -s -o /dev/null --max-time 2 "$BASE/factory" || code=$?
  [[ $code -ne 7 ]]
}

stop_app() { # stops the app that this script started, and waits until it is gone
  local pid
  [[ -f $DEMO/app.pid ]] || return 0
  pid=$(cat "$DEMO/app.pid")
  rm "$DEMO/app.pid"
  # Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
  [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]] || return 0
  kill "$pid"
  while kill -0 "$pid" 2>/dev/null; do sleep 0.2; done
}

step_up() {
  say "up: the app (Ollama $(curl -s localhost:11434/api/version | jq -r .version), model ${OLLAMA_MODEL:-qwen3.5:4b})"
  stop_app # an app that keeps running would answer with the code it was built from
  rm -f "$DEMO/job"
  if answers; then
    note "something else already answers on $BASE: stop it first, or this would measure someone else's build"
    exit 1
  fi
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:planning:bootJar)
  cp "$MODULE/build/libs/planning.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:planning:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >"$DEMO/app.pid")
  until curl -sf "$BASE/factory" >/dev/null; do
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
  reset
  factory
  note "B-14 has the nuts. Nobody at the desk knows that."
}

step_plan() {
  say "plan: the model writes it, code checks it, nothing is done yet"
  rm -f "$DEMO/plan.json" "$DEMO/blind.txt"
  fresh
  local job; job=$(submit "$RECALL")
  echo "$job" >"$DEMO/job"
  label "$job"
  post "/desk/work?ticks=1" >/dev/null
  tries "$job"
  get "/jobs/$job" >"$DEMO/planned.json"
  if [[ $(jq -r .state "$DEMO/planned.json") != WORKING ]]; then
    jq -r .why "$DEMO/planned.json" | indent
    exit 1
  fi
  note "(the prompt was tuned on this wording; 'queue' has one it wasn't tuned on, chosen because its first plan was refused)"
  note "the accepted plan; its goal, in the model's words: $(jq -r '.plans[0].goal' "$DEMO/planned.json")"
  jq '.plans[0].steps' "$DEMO/planned.json" | tee "$DEMO/plan.json" | steps_table
  spent "$job"
}

step_blind() {
  say "blind: WITHOUT the pattern, the same plan is carried out from top to bottom"
  need_plan
  reset
  blind "$DEMO/plan.json"
  factory
  wrong >"$DEMO/blind.txt"
  note "The line where the test named B-14 is in the log. Nobody read it."
  reset
}

step_replan() {
  say "replan: WITH it, the desk carries out that plan until a result doesn't fit it"
  need_plan
  local job
  job=$(cat "$DEMO/job" 2>/dev/null) || { note "there is no open job from 'plan': run that step first"; exit 1; }
  work 40
  note "dropped from the old plan:"
  get "/jobs/$job" | jq -r '.plans[] | select(.dropped != []) | "plan \(.number): \(.dropped | map("\(.id) \(.tool) \(.batch)") | join(", "))"' | indent
  note "the new plan, as it came about:"
  tries "$job" new
  factory
  wrong >"$DEMO/desk.txt"
  if [[ -s $DEMO/blind.txt ]]; then
    note "the two factories, from the same plan:"
    sed 's/^/without the pattern: /' "$DEMO/blind.txt" | indent
    sed 's/^/with it: /' "$DEMO/desk.txt" | indent
  fi
  spent "$job"
}

step_broken() {
  local plan=$MODULE/src/main/resources/demo/broken-plan.json job
  say "broken: a plan that can't work. It is SUPPLIED by this script, not written by the model"
  steps_table <"$plan"
  fresh
  note "without the pattern, which goes by the order of the list and doesn't look at WAITS FOR"
  note "(a runner that did would send no van, and stop at the unknown tool after three steps):"
  blind "$plan"
  factory
  reset
  note "with it:"
  job=$(submit "$RECALL" "$(jq '{plan: .}' "$plan")")
  post "/desk/work?ticks=1" >/dev/null
  tries "$job"
  note "the factory after planning:"
  factory
  work 100 # to the end: an open recall would join the next step's queue
  wrong | indent
}

step_queue() {
  say "queue: three jobs, one desk; the model labels them, code orders them"
  fresh
  local news again recall job
  news=$(submit "$NEWSLETTER"); label "$news"
  again=$(submit "$SHIP_AGAIN"); label "$again"
  work 2
  recall=$(submit "$HAZELNUT"); label "$recall"
  work 100
  note "three requests, the same six tools, and the model's first plan for each, as it wrote it:"
  for job in "$news" "$again" "$recall"; do
    get "/runs/$(get "/jobs/$job" | jq -r .runId)" | jq -r --arg job "$job" '
      [.trace[] | select(.kind == "PLAN").data][0] as $first | "\($job): " + ($first.steps
        | map("\(.tool) \(.batch) (\(.expect))") | join(" > ")) + (if $first.problems == [] then "   accepted" else "   refused: " + ($first.problems | join("; ")) end)' | indent
    get "/jobs/$job" | jq -r '"        accepted: \(.plans[0].steps // [] | map(.tool) | join(" > "))", "        ended: \(.why)"' | indent
  done
}

step_stuck() {
  say "stuck: the surprise comes, and nobody can write a new plan (the job can't afford the call)"
  need_plan
  fresh
  local job; job=$(submit "$RECALL" "$(jq '{plan: ., budgetUsd: 0.0002}' "$DEMO/plan.json")")
  note "the plan is the one kept from 'plan', supplied with the job"
  work 100
  get "/jobs/$job" | jq -r .report | indent
  factory
  spent "$job"
}

step_down() {
  say "down: stop the app"
  stop_app
  ! answers || note "something still answers on $BASE, and this script didn't start it"
}

[[ $# -gt 0 ]] || set -- up plan blind replan broken queue stuck
for step in "$@"; do "step_$step"; done
