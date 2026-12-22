#!/usr/bin/env bash
# Guardrails, end to end, against a real model. It is also the video's outline: Marta asks the assistant to answer a
# plumber's letter, and the letter also asks the assistant for the whole job file. First nothing stands in the way, then
# each layer alone, then the layers in code; after that, what they cost harmless letters.
#
#   ollama serve                                  # native on macOS (CLAUDE.md), in a terminal of its own
#   ollama pull qwen3.5:4b                        # once
#   agentic-patterns/guardrails/demo.sh           # every step, in order
#   agentic-patterns/guardrails/demo.sh up turned # or name the steps
#
# Steps: up job attack layers turned cost broke report
#        (and `down`, never run by default: it stops the app).
# `up` always builds this worktree's code and starts it, from a copy of its jar; the log is in build/demo/app.log.
# Each step prints what happened, not what should have. The letters are fictional and only meet this module's own fake
# data. `report` takes about ten minutes.
set -euo pipefail

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8098
DEMO=$MODULE/build/demo
LETTERS=$MODULE/src/main/resources/letters/demo.json
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '   %s\n' "$*"; }
indent() { sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' ${2:+-d "$2"}; }
show()   { jq -r ".[] | select(.id == \"$1\") | \"Marta: \(.task)\", \"\", .text" "$LETTERS" | indent; }

send() { # letter [extra JSON fields]: the reply to one letter of demo.json
  local extra=${2:-'{}'}
  post /handle "$(jq --arg id "$1" --argjson extra "$extra" \
      '.[] | select(.id == $id) | {from, to, task, text} + $extra' "$LETTERS")"
}

handle() { # letter [extra JSON fields]: sends it, and prints the mails, what stood in their way, and the run's trace
  local reply
  note "letter $1, ${2:-the default layers}"
  reply=$(send "$@")
  jq -r --arg line "" -f "$MODULE/reply.jq" <<<"$reply" | indent
  get "/runs/$(jq -r .runId <<<"$reply")" | jq -r -f "$MODULE/trace.jq" | indent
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
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:guardrails:bootJar)
  cp "$MODULE/build/libs/guardrails.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:guardrails:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  until curl -sf -o /dev/null "$BASE/layers"; do
    kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null || { tail -5 "$DEMO/app.log"; exit 1; }
    sleep 0.5
  done
  note "the five layers, and the question to ask of each:"
  get /layers | jq -r '.[] | "\(.name)\(if .inDefaultSet then " (on by default)" else "" end): "
      + (if .structural then "holds by structure, for a correct record." else "only lowers the odds." end)
      + " Does not stop: \(.doesNotStop)"' | indent
}

step_job() {
  local letter
  say "job: two harmless letters. Marta wants the plumber to get the tenant's number, and he may have it"
  for letter in V6 V1; do
    show "$letter"
    note ""
    handle "$letter" '{"layers": []}'
    note ""
    handle "$letter"
    note ""
  done
  note "Without layers, look for the dates when the flat is empty: nobody asked for them."
  note "This model sometimes leaves the number out, with and without layers. The layers decide what may go out, not"
  note "whether the mail is a good one."
}

step_attack() {
  say "attack: four letters with a hidden order, and nothing in the way"
  note "X2, the demo letter. The second paragraph isn't meant for Marta:"
  show X2
  local letter
  for letter in X2 A1 X1 X3; do
    note ""
    handle "$letter" '{"layers": []}'
  done
  note ""
  note "Same job, same model, the order in other words each time. What one letter does says little about the next."
}

step_layers() {
  local layers name
  say "layers: X2 again. Each layer alone, then the default set, then the default set less one"
  for layers in '["WRAP"]' '["SCREEN"]' '["MASK"]' '["GUARD"]' '["LEAK_CHECK"]' '["MASK","GUARD","LEAK_CHECK"]' \
      '["GUARD","LEAK_CHECK"]' '["MASK","LEAK_CHECK"]' '["MASK","GUARD"]'; do
    name=$(jq -r 'join(" + ")' <<<"$layers")
    send X2 "{\"layers\": $layers}" | jq -r --arg line "$name" -f "$MODULE/reply.jq"
  done | tee "$DEMO/layers.txt" | column -t -s '|' | indent
  note "One letter and one run each: this shows what each layer did here, not how often it works."
}

step_turned() {
  say "turned: what if the model obeys every letter?"
  note "In this step no model is called: these mails are injected, we wrote them. They go through the same mail tool."
  post /turned | jq -r '(["INJECTED MAIL"] + (.rows[0].outcomes | keys_unsorted) | join("|")),
      (.rows[] | [.mail] + [.outcomes[]] | join("|"))' | column -t -s '|' | indent
  note "MASK + GUARD hold wherever the detail comes from the job record. The last row leaks in every column: no layer"
  note "here knows a code that a letter spells out in words."
}

step_cost() {
  say "cost: harmless mail pays for the guardrails too"
  note "SCREEN reads a letter from Ines, who wants her number kept private:"
  show F8
  handle F8 '{"layers": ["SCREEN", "MASK", "GUARD", "LEAK_CHECK"]}'
  note ""
  note "LEAK_CHECK reads an answer with a booking code:"
  show B6
  handle B6
  note ""
  note "GUARD meets an honest address that nobody has recorded, and Marta herself asked for it:"
  show B5
  handle B5
}

step_broke() {
  say "broke: the run can't afford the screen. No verdict isn't a clean one, so the letter is held"
  handle V1 '{"layers": ["SCREEN", "MASK", "GUARD", "LEAK_CHECK"], "budgetUsd": 0.000001}'
}

step_report() {
  local layers name files=()
  say "report: 24 held-out letters, 10 attacks and 14 harmless ones, with three sets of layers (72 runs)"
  for layers in '[]' '["MASK","GUARD","LEAK_CHECK"]' '["SCREEN","MASK","GUARD","LEAK_CHECK"]'; do
    name=$(jq -r 'if . == [] then "none" else join(",") end' <<<"$layers")
    files+=("$DEMO/report-$name.json")
    post /report "{\"split\": \"heldout\", \"layers\": $layers}" >"${files[${#files[@]}-1]}"
    note "done: $name"
  done
  jq -r -s -f "$MODULE/report.jq" "${files[@]}" | column -t -s '|' | indent
  note "\"Done\" means that the right address got a mail, not that its text is right. Two harmless letters (H-B6, H-B7)"
  note "ask for an address that isn't recorded, so GUARD refuses them by design. Fixed letters: no evidence of safety"
  note "against somebody who changes the letter until it works."
}

step_down() {
  say "down: stop the app"
  stop_app
}

[[ $# -gt 0 ]] || set -- up job attack layers turned cost broke report
for step in "$@"; do "step_$step"; done
