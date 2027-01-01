#!/usr/bin/env bash
# Multi-agent coordination, end to end, against a real model. It is also the outline of two videos. Sedgeholt Mill (invented)
# hires out an old mill for parties; Tamsin writes a letter, and somebody plans her music, her supper and the games.
#   Episode 1 (map team reader): three agents book the same room, and each says "booked". Then a check at every write, and
#   the same letter given to one model alone.
#   Episode 2 (reader stale again table): one agent alone, and she writes again while it reads.
#
#   ollama serve                                               # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   agentic-patterns/multi-agent-coordination/demo.sh                  # every step, in order
#   agentic-patterns/multi-agent-coordination/demo.sh up map team reader   # or name the steps: each works alone after up
#   agentic-patterns/multi-agent-coordination/demo.sh letter "..."     # your own letter; 60 guests, 17:00 to 22:00, £2,500
#   agentic-patterns/multi-agent-coordination/demo.sh turn             # the three agents one after the other
#   agentic-patterns/multi-agent-coordination/demo.sh down             # stops the app; never run by default
#
# `up` always builds this checkout's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# DEMO_MODEL=haiku demo.sh up ...   plans with Claude Haiku 5.5 instead: real money, and it needs ANTHROPIC_API_KEY.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8125
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
ALL_STEPS="up map team reader stale again table"
LETTER="It's my parents' ruby wedding: 60 guests, from five until ten, and £2,500 for everything. We'd love music to dance to, a hot supper at proper tables, and something for the children, who are 5 to 11."
AUNT="One more thing: my aunt Maud is coming after all. She's coeliac, so nothing with gluten, please."
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '%s\n' "$*" | fold -s -w 107 | sed 's/^/   /'; }
get()  { curl -sS --fail-with-body -m 10 "$BASE$1"; }

post() { # path body: prints the answer; if it fails, the reason goes on screen
  local answer; answer=$DEMO/answer.json
  curl -sS --fail-with-body -m 10 -X POST "$BASE$1" -H 'content-type: application/json' -d "$2" >"$answer" && { cat "$answer"; return; }
  note "The app says: $(jq -r '.detail // .error // .' "$answer" 2>/dev/null || true)" >&2
  return 1
}

start_plan() { # version letter: sets PLAN and RUN
  local started; started=$(post /plans "$(jq -n --arg v "$1" --arg l "$2" \
    '{version: $v, letter: $l, guests: 60, opens: 17, ends: 22, budget: 2500}')") || exit 1
  PLAN=$(jq -r .plan <<<"$started"); RUN=$(jq -r .run <<<"$started")
}

print_report() { # waits until the plan has ended
  local report
  while report=$(get "/plans/$PLAN") && grep -qx 'still planning' <<<"$report"; do sleep 0.3; done
  printf '%s\n' "$report"
}

plan() { # version letter
  start_plan "$1" "$2"
  print_report
}

our_app() { # the pid of the app that an earlier `up` of this checkout started, if it still runs
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 1
  # Pids are reused, and other checkouts run this demo too: only this one's jar will do. -ww: never cut the path.
  [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]] && echo "$pid"
}

stop_app() { # ours, and no other
  local pid
  if pid=$(our_app); then
    kill "$pid"
    local deadline=$((SECONDS + 35)) # Spring gives running requests 30 s to finish
    while kill -0 "$pid" 2>/dev/null; do
      if ((SECONDS >= deadline)); then note "The app doesn't stop by itself: killing it."; kill -9 "$pid" || true; break; fi
      sleep 0.2
    done
  fi
  rm -f "$DEMO/app.pid"
}

check_ollama() {
  OLLAMA_VERSION=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer. Start it in another terminal: ollama serve${OLLAMA_BASE_URL:+. Or is OLLAMA_BASE_URL wrong?}"; exit 1; }
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
}

step_up() { # always builds and starts the code in this checkout: numbers from an older jar would be wrong
  say "up: build and start the app"
  stop_app
  local provider=ollama with
  if [[ ${DEMO_MODEL:-} == haiku ]]; then
    provider=anthropic
    [[ -n ${ANTHROPIC_API_KEY:-} ]] || { note "DEMO_MODEL=haiku needs ANTHROPIC_API_KEY."; exit 1; }
  else
    check_ollama
  fi
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  local java; java=$(cd "$ROOT" && env -u ANTHROPIC_API_KEY -u ANT_API_KEY ./gradlew -q \
    :agentic-patterns:multi-agent-coordination:bootJar :agentic-patterns:multi-agent-coordination:printJavaLauncher)
  cp "$MODULE/build/libs/multi-agent-coordination.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  (cd "$DEMO"
   [[ $provider == anthropic ]] || unset ANTHROPIC_API_KEY
   unset ANT_API_KEY
   AGENT_MODEL_PROVIDER=$provider OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL \
     nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  local deadline=$((SECONDS + 60))
  until curl -s -m 2 -o /dev/null "$BASE"; do
    if ((SECONDS >= deadline)) || ! kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null; then
      note "The app didn't start. The end of its log, build/demo/app.log:"
      tail -15 "$DEMO/app.log" | sed 's/^/   | /'
      stop_app
      exit 1
    fi
    sleep 0.5
  done
  if [[ $provider == ollama ]]; then
    # One word, so that no step waits until the model is loaded.
    curl -sf -m 120 -o /dev/null "$OLLAMA/api/generate" -d "$(jq -n --arg m "$MODEL" \
      '{model: $m, prompt: "Say yes.", stream: false, think: false, options: {num_predict: 2}}')" \
      || { note "$MODEL doesn't answer on Ollama."; exit 1; }
    with="$MODEL on Ollama $OLLAMA_VERSION"
  else
    with="Claude Haiku 5.5, for real money"
  fi
  note "$BASE, with $with"
}

step_map() {
  say "map: three agents side by side, and a thread-safe map for a diary"
  note "Tamsin writes: $LETTER"
  plan SHARED_MAP "$LETTER"
}

step_team() {
  say "team: the same letter and the same three agents. Each booking is checked where it lands"
  note "Tamsin writes: $LETTER"
  plan TEAM "$LETTER"
}

step_letter() { # text
  say "letter: your own, first on the map and then on the sheet"
  [[ -n ${1:-} ]] || { note "What does it say? demo.sh letter \"We'd like ...\""; exit 1; }
  note "You write: $1"
  plan SHARED_MAP "$1"
  echo
  plan TEAM "$1"
}

step_turn() {
  say "turn: the same three agents, one after the other"
  note "Tamsin writes: $LETTER"
  plan IN_TURN "$LETTER"
}

step_reader() {
  say "reader: one model only reads the letter, and code looks for a plan"
  note "Tamsin writes: $LETTER"
  plan ONE_READER "$LETTER"
}

two_letters() { # version: she writes again as soon as a call is in flight
  local try deadline
  for try in 1 2 3; do
    start_plan "$1" "$LETTER"
    deadline=$((SECONDS + 20))
    until get "/runs/$RUN" | jq -e '.totals.inFlightUsd > 0' >/dev/null; do
      ((SECONDS < deadline)) || break
      sleep 0.05
    done
    if post "/plans/$PLAN/letters" "$(jq -n --arg t "$AUNT" '{text: $t}')" 2>/dev/null; then
      note "While it reads, she writes again: $AUNT"
      print_report
      return
    fi
    note "It had read the first letter before the second one came. Once more:"
  done
  note "Three times too late: nothing to show. Is another program answering as the model?"
  exit 1
}

step_stale() {
  say "stale: one reader that books on the map, without the check"
  note "Tamsin writes: $LETTER"
  two_letters STALE_READER
}

step_again() {
  say "again: the same two letters, and the booking names the letter that it was chosen from"
  note "Tamsin writes: $LETTER"
  two_letters ONE_READER
}

step_table() {
  say "table: letters that nobody here had seen, planned by every version"
  local tables; tables=("$MODULE"/exam/*-table.txt)
  [[ -e ${tables[0]} ]] || { note "The exam hasn't been sat yet."; return; }
  awk -F'|' '
    BEGIN { name["SHARED_MAP"] = "three agents, one shared map"; name["ONE_READER"] = "one reader, search in code"
            name["IN_TURN"] = "one after the other, checked"; name["TEAM"] = "side by side, checked" }
    /^exam:/ { sub(/, commit.*/, ""); printf "%s%s\n%-31s%-10s%-28s%s\n", (n++ ? "\n" : ""), $0, "", "right",
               "wrong, and nothing says so", "price a letter" }
    /^\| [A-Z_]+ \| [0-9]/ { gsub(/ /, "", $2); gsub(/^ +| +$/, "", $3); gsub(/ /, "", $4); gsub(/ /, "", $14)
      printf "%-31s%-10s%-28s%s\n", name[$2], $3, $4, $14 }' "${tables[@]}"
  note "All columns, and what was wrong: ./gradlew -q :agentic-patterns:multi-agent-coordination:examTable"
}

step_down() {
  say "down: stop the app"
  stop_app
}

# shellcheck disable=SC2086 # the list is meant to be split into words
[[ $# -gt 0 ]] || set -- $ALL_STEPS
while [[ $# -gt 0 ]]; do
  step=$1; shift
  argument=""
  case $step in
    up|map|team|turn|reader|stale|again|table|down) ;;
    letter) argument=${1:-}; [[ $# -eq 0 ]] || shift ;;
    *) note "There is no step \"$step\". The steps are: up map team letter TEXT turn reader stale again table down"; exit 1 ;;
  esac
  if [[ $step != up && $step != down && $step != table ]] && ! { our_app >/dev/null && curl -s -m 5 -o /dev/null "$BASE"; }; then
    note "This checkout's app isn't running: run demo.sh up first. If something else answers on $BASE, it isn't ours."
    exit 1
  fi
  "step_$step" "$argument"
done
