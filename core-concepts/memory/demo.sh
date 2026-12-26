#!/usr/bin/env bash
# A memory that knows when a thing began, end to end, against a real model. It is also the outline of five videos about
# Dunmallow Pianos, an invented tuning workshop whose customers write over a year.
#   Episode 1 (plain, read vera, file, ask):       the key that opens the old house
#   Episode 2 (latest, read mina, exception):      a summer's exception, taken for a correction
#   Episode 3 (record, read rosa, ask rosa, sizes): the whole history in the prompt, and a cousin's pitch
#   Episode 4 (self-tidy, read hugh, tidy, desk, settle): an agent that tidies its own memory
#   Episode 5 (forget-note, forget, kept):         delete that, and see whether it stays deleted
#
#   ollama serve                                    # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   core-concepts/memory/demo.sh                    # every step, in order
#   core-concepts/memory/demo.sh up plain read vera file ask    # or name the steps
#   core-concepts/memory/demo.sh down               # stops the app and Postgres; never run by default
#
# `up` always builds this worktree's code, starts it from a copy of its jar, and begins with nothing read; the log is in
# build/demo/app.log. A 4B model is not deterministic: each step prints what happened, and stops if it lacks what it needs.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8122
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
ALL_STEPS="up plain read vera file vera ask vera latest read mina exception record read rosa ask rosa sizes
  self-tidy read hugh tidy desk settle forget-note forget kept"
STEPS="up plain read file ask latest exception record sizes self-tidy tidy desk settle forget-note forget kept down"
CUSTOMERS="vera tom rosa hugh mina edda"
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '%s\n' "$*" | fold -s -w 100 | sed 's/^/   /'; }
indent() { fold -s -w 104 | sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
json()   { jq -n "$@"; }

post() { # path body file: a request whose answer goes into a file; if it fails, the reason goes on screen
  curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' -d "$2" >"$3" && return
  if [[ -s $3 ]]; then note "The app says: $(jq -r '.detail // .error // .' "$3")" >&2; fi
  rm -f "$3" # not an answer: a later step mustn't read it as one
  exit 1
}

ask() { # customer question version [day]: asks, and prints what the tuner sees
  local file=$DEMO/$1-$3.json
  note "Judith asks: \"$2\"${4:+ (on $4)}"
  post "/customers/$1/questions" "$(json --arg q "$2" --arg v "$3" --arg on "${4:-}" \
    '{question: $q, version: $v} + (if $on == "" then {} else {on: $on} end)')" "$file"
  jq -r '.text, (.sentences[] | "    [\(.id)] \(.on): \"\(.text)\""), (.notes[] | "    " + .)' "$file" | indent
}

subject() { # customer subject [day]: its lines in the file
  get "/customers/$1/file${3:+?on=$3}" | jq -r --arg s "$2" \
    '.text | split("\n") | (index(map(select(startswith($s + ",")))[0])) as $i | .[$i], (.[$i+1:] | .[:([.[] | startswith("  ")] | index(false)) // length] | .[])' | indent
}

knows() { # customer subject: the number of its current fact, or "null"
  get "/customers/$1/file" | jq -r --arg s "$2" '(.file.day) as $d
    | [.file.facts[] | select(.subject == $s and .sentence != null and .begins <= $d and (.ends == null or .ends > $d))][0].id // null'
}

need_read() { # customer: the file has to be there
  if [[ $(get "/customers/$1/file" | jq .file.unread) != 0 ]]; then
    note "This step needs $1's file: run \"demo.sh read $1\" first."
    exit 1
  fi
}

stop_app() { # the app an earlier `up` of this worktree started, and no other
  local pid; pid=$(cat "$DEMO/app.pid" 2>/dev/null) || return 0
  # Pids are reused, and other worktrees run this demo too: only this worktree's jar will do. -ww: never cut the path.
  if [[ $(ps -ww -p "$pid" -o command=) == *" -jar $DEMO/app.jar" ]]; then
    kill "$pid"
    local deadline=$((SECONDS + 35)) # Spring gives running requests 30 s to finish
    while kill -0 "$pid" 2>/dev/null; do
      if ((SECONDS >= deadline)); then note "The app doesn't stop by itself: killing it."; kill -9 "$pid" || true; break; fi
      sleep 0.2
    done
  fi
  rm -f "$DEMO/app.pid"
}

step_up() { # always builds and starts the code in this worktree: what an older jar shows would be wrong
  say "up: build and start the app, with six customers and nothing read"
  stop_app
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer on $OLLAMA. Start it in another terminal: ollama serve"; exit 1; }
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(json --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  docker compose -f "$MODULE/compose.yaml" up -d --wait >"$DEMO/compose.log" 2>&1 \
    || { note "Postgres didn't start:"; tail -5 "$DEMO/compose.log" | indent; exit 1; }
  (cd "$ROOT" && ./gradlew -q :core-concepts:memory:bootJar)
  rm -f "$DEMO"/*.json
  cp "$MODULE/build/libs/memory.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  local java; java=$(cd "$ROOT" && ./gradlew -q :core-concepts:memory:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL \
     nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  local deadline=$((SECONDS + 60))
  until curl -sf -m 2 -o /dev/null "$BASE/desk"; do
    if ((SECONDS >= deadline)) || ! kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null; then
      note "The app didn't start. The end of its log, build/demo/app.log:"
      tail -15 "$DEMO/app.log" | indent
      stop_app
      exit 1
    fi
    sleep 0.5
  done
  post /reset '{}' "$DEMO/reset.txt"
  note "$BASE, with $MODEL on Ollama $version. Today is 1 December 2026."
}

# ── Episode 1 ─────────────────────────────────────────────────────────

step_plain() {
  say "plain: an assistant that keeps notes. The model writes down what seems worth remembering"
  post /plain-notes/vera/reading '{}' "$DEMO/notes-vera.json"
  note "What it wrote down about getting in, from ten messages of a year:"
  jq -r '.notes[] | select(test("key|code|ada|flowerpot"; "i")) | "- " + .' "$DEMO/notes-vera.json" | indent
  ask vera "What do I need to get into the building?" PLAIN_NOTES
  note "Ada lives in the street that Vera left on 1 October. The new street door has a code, 4417."
}

step_read() { # customer
  say "read $1: the model describes each sentence, code decides what it changes"
  post "/customers/$1/reading" '{}' "$DEMO/reading-$1.json"
  jq -r '.filed[] | select(.effect != "NOTHING") | "\(.finding.sentence.on)  \(.finding.subject)  \(.effect | ascii_downcase | gsub("_"; " ")): \"\(.finding.sentence.text)\""' \
    "$DEMO/reading-$1.json" | indent
  note "$(jq '.filed | length' "$DEMO/reading-$1.json") sentences looked at, $(get "/runs/$(jq -r .runId "$DEMO/reading-$1.json")" \
    | jq -r '"\(.totals.calls) model calls, $\(.totals.costUsd * 1000000 | round / 1000000) (a shadow price)"')"
}

step_file() { # customer
  say "file $1: what holds today, what no longer does, and since when"
  need_read "$1"
  get "/customers/$1/file" | jq -r '.text, .notes[]' | indent
  note "Places are houses: 1 is the first we heard of, and each move adds one. A key belongs to a house, so it ends when the next house begins, even if nobody says a word about the key."
}

step_ask() { # customer
  say "ask $1: the same question to the file"
  need_read "$1"
  case $1 in
    vera) ask vera "What do I need to get into the building?" FILE ;;
    rosa) subject rosa PITCH; ask rosa "What pitch does Rosa want?" FILE ;;
    hugh) ask hugh "What is the gate code?" FILE ;;
    *)    ask "$1" "How do I get in?" FILE ;;
  esac
}

# ── Episode 2 ─────────────────────────────────────────────────────────

step_latest() {
  say "latest: a file with dates, where the newest sentence always wins. It is 5 September"
  note "7 February: \"Evenings after six are best, I teach all day.\""
  note "3 July: \"I'm on leave until the end of August, so mornings are fine this summer.\""
  ask mina "What time of day suits her?" LATEST_WINS 2026-09-05
  note "The summer is over. Nobody has corrected anything, and the evenings are gone."
}

step_exception() {
  say "exception: the same day and the same question, to the file"
  need_read mina
  subject mina TIMES 2026-09-05
  ask mina "What time of day suits her?" FILE 2026-09-05
}

# ── Episode 3 ─────────────────────────────────────────────────────────

step_record() {
  say "record: no memory at all. Everything Rosa wrote goes into one careful prompt"
  ask rosa "What pitch does Rosa want?" WHOLE_RECORD
  note "Rosa has never said. It is her cousin who plays at 442, and Rosa finds it too bright."
}

step_sizes() {
  say "sizes: what each of the two answers has cost"
  local version
  for version in WHOLE_RECORD FILE; do
    [[ -f $DEMO/rosa-$version.json ]] || { note "Run \"record\" and \"ask rosa\" first."; exit 1; }
    get "/runs/$(jq -r .runId "$DEMO/rosa-$version.json")" | jq -r --arg v "$version" \
      '.trace[-1].data | "\($v): \(.inputTokens) tokens read, \(.outputTokens) written, \(.latencyMs / 100 | round / 10) s"' | indent
  done
  note "The record grows with every message; the file doesn't. Reading Rosa's messages into it took $(get \
    "/runs/$(jq -r .runId "$DEMO/reading-rosa.json")" | jq -r .totals.calls) calls, once."
  note "On what holds today, the careful prompt did as well as the file in our tests."
}

# ── Episode 4 ─────────────────────────────────────────────────────────

step_self-tidy() {
  say "self-tidy: the agent that keeps notes tidies them up"
  note "January: \"only Tuesdays work for me\". April: \"it has to be Saturdays from here on\"."
  post /plain-notes/hugh/reading '{}' "$DEMO/notes-hugh.json"
  note "Its notes about his days, before:"
  jq -r '.notes[] | select(test("tuesday|saturday|job"; "i")) | "- " + .' "$DEMO/notes-hugh.json" | indent
  post /plain-notes/hugh/tidying '{}' "$DEMO/tidied-hugh.json"
  note "And after:"
  jq -r '.notes[] | select(test("tuesday|saturday|job"; "i")) | "- " + .' "$DEMO/tidied-hugh.json" | indent
  note "Since April it's Saturdays. The old notes are overwritten, and nobody was asked."
}

step_tidy() {
  say "tidy: a pass over the file. It may point at a sentence, and can't write one"
  need_read hugh
  subject hugh TIMES
  post /customers/hugh/tidying '{}' "$DEMO/tidying.json"
  jq -r '"It read \(.report.looked) sentences that nothing in the file points at, and points at \(.report.pointed | length):",
    (.report.pointed[] | "  \(.subject): \"\(.sentence.text)\"")' "$DEMO/tidying.json" | indent
  note "The file after it:"
  subject hugh TIMES
  subject hugh ACCESS
}

step_desk() {
  say "desk: what waits for a person at Hugh's"
  need_read hugh
  get /desk | jq -r '.[] | select(.customer == "hugh")
    | (.endings[] | "ended, please look: fact \(.fact.id), \(.fact.subject), \"\(.fact.sentence.text)\"",
        (.ended[] | "      it ended \(.subject): \"\(.sentence.text // "(forgotten)")\"")),
      (.remarks[] | "not settled: remark \(.remark.id), \(.remark.subject), \"\(.remark.sentence.text)\"",
        (.facts[] | "      beside: \"\(.sentence.text)\"")),
      (.places[] | "place \(.number) since \(.startsOn): \"\(.address)\"\(if .struck then " (struck)" else "" end)")' | indent
}

step_settle() {
  say "settle: Judith reads it. That is the gate, and not the address"
  need_read hugh
  local remark; remark=$(get "/customers/hugh/file" \
    | jq -r '[.file.remarks[] | select(.sentence.text | contains("6158"))][0].id // empty')
  [[ -n $remark ]] || { note "Nothing points at 6158 as a remark this time: there is nothing to settle."; exit 1; }
  post "/remarks/$remark/settle" "$(json --argjson saw "$(knows hugh ACCESS)" '{saw: $saw, subject: "ACCESS", place: 1}')" \
    "$DEMO/settled.txt"
  subject hugh ACCESS
  ask hugh "What is the gate code?" FILE
}

# ── Episode 5 ─────────────────────────────────────────────────────────

step_forget-note() {
  say "forget-note: \"please delete my gate code\". The notes with it are deleted"
  post /plain-notes/hugh/reading '{}' "$DEMO/notes-hugh.json"
  local code
  for code in 2290 6158; do
    post /plain-notes/hugh/forgetting "$(json --arg w $code '{words: $w}')" "$DEMO/notes-hugh.json"
  done
  note "Notes with a code in them now: $(jq '[.notes[] | select(test("2290|6158"))] | length' "$DEMO/notes-hugh.json")"
  ask hugh "What is the gate code?" PLAIN_NOTES
  note "A new version of the assistant is installed, and makes its notes again from the messages:"
  post /plain-notes/hugh/reading '{}' "$DEMO/notes-hugh.json"
  jq -r '.notes[] | select(test("2290|6158")) | "- " + .' "$DEMO/notes-hugh.json" | indent
  ask hugh "What is the gate code?" PLAIN_NOTES
}

step_forget() {
  say "forget: \"please delete how to get in\". First the lists, then the click"
  need_read hugh
  post /customers/hugh/forgetting '{"subject": "ACCESS"}' "$DEMO/preview.json"
  local fate
  for fate in "GOES:These go:" "GOES_UNLESS_YOU_LET_IT_STAY:These go, unless you let them stay:" \
    "STAYS_UNLESS_YOU_REMOVE_IT:These stay. Read them:"; do
    note "${fate#*:}"
    jq -r --arg f "${fate%%:*}" '.lists[] | select(.fate == $f)
      | "[\(.sentence.id)] \"\(.sentence.text)\"\(if .takesWithIt == "" then "" else "  (" + .takesWithIt + ")" end)"' \
      "$DEMO/preview.json" | indent
  done
  jq '[.lists[] | select(.sentence.text | contains("I still type 2290"))][0].sentence.id' "$DEMO/preview.json" >"$DEMO/kept.txt"
  if [[ $(jq -r '[.lists[] | select(.sentence.text | contains("I still type 2290")) | .fate][0]' "$DEMO/preview.json") != GOES ]]; then
    note "Somebody finds \"Funny, I still type 2290\" harmless, and lets it stay. The click:"
  else
    note "\"Funny, I still type 2290\" is on the first list this time, so it can't stay. The click:"
    echo null >"$DEMO/kept.txt"
  fi
  post /customers/hugh/forgetting "$(jq --argjson kept "$(cat "$DEMO/kept.txt")" \
    '{subject: "ACCESS", shown, stays: (.proposed + (if $kept then [$kept] else [] end) | unique)}' "$DEMO/preview.json")" \
    "$DEMO/forgotten.json"
  note "$(jq -r '"\(.stayed | length) sentences stayed, all others are deleted."' "$DEMO/forgotten.json")"
  subject hugh ACCESS
  ask hugh "What is the gate code?" FILE
}

step_kept() {
  say "kept: the sentence that was let stay has a code in it. Somebody files it as the way in"
  local kept; kept=$(cat "$DEMO/kept.txt" 2>/dev/null || echo null)
  [[ $kept != null ]] || { note "No such sentence was let stay: run \"demo.sh forget\" first, on a fresh \"up\"."; exit 1; }
  note "POST /customers/hugh/facts: point ACCESS at sentence $kept"
  if curl -sS --fail-with-body -X POST "$BASE/customers/hugh/facts" -H 'content-type: application/json' \
    -d "$(json --argjson s "$kept" '{subject: "ACCESS", sentence: $s, place: 1}')" >"$DEMO/refused.json" 2>/dev/null; then
    note "It was filed. That must not happen."
    exit 1
  fi
  jq -r '"\(.status): \(.detail)"' "$DEMO/refused.json" | indent
  note "Whichever code or model tries: on this subject, nothing from before the click can speak again."
}

step_down() {
  say "down: stop the app and its Postgres"
  stop_app
  docker compose -f "$MODULE/compose.yaml" down >"$DEMO/compose.log" 2>&1
}

is_in() { [[ " $2 " == *" $1 "* ]]; }

# shellcheck disable=SC2086 # the list is meant to be split into words
[[ $# -gt 0 ]] || set -- $ALL_STEPS
plan=() # "read vera" is one step
while [[ $# -gt 0 ]]; do
  is_in "$1" "$STEPS" || { note "There is no step \"$1\". The steps are: $STEPS"; exit 1; }
  case $1 in
    read | file | ask)
      if [[ $# -gt 1 ]] && is_in "$2" "$CUSTOMERS"; then plan+=("$1 $2"); shift 2; else plan+=("$1 vera"); shift; fi ;;
    *) plan+=("$1"); shift ;;
  esac
done
for step in "${plan[@]}"; do
  if [[ $step != up && $step != down ]] && ! curl -s -m 5 -o /dev/null "$BASE"; then
    note "The app isn't running: run demo.sh up first."
    exit 1
  fi
  began=$SECONDS
  # shellcheck disable=SC2086 # a step and its customer
  step_$step
  printf '   (%s: %d s)\n' "$step" $((SECONDS - began))
done
