#!/usr/bin/env bash
# A memory that knows when a thing began, end to end, against a real model. It is also the outline of five videos about
# Dunmallow Pianos, an invented tuning workshop whose customers write over a year.
#   Episode 1 (plain, read vera, file, ask):       the key that opens the old house
#   Episode 2 (latest, read mina, exception):      a summer's exception, taken for a correction
#   Episode 3 (record, read rosa, ask rosa, sizes): the whole history in the prompt, and a cousin's pitch
#   Episode 4 (self-tidy, read hugh, tidy, desk, settle): an agent that tidies its own memory
#   Episode 5 (read hugh, forget-note, forget, again, kept): delete that, and see whether it stays deleted
#
#   ollama serve                                    # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   core-concepts/memory/demo.sh                    # every step, in order
#   core-concepts/memory/demo.sh up plain read vera file ask    # or name the steps
#   core-concepts/memory/demo.sh down               # stops what this checkout's `up` started; never run by default
#
# `up` always builds this worktree's code, starts it from a copy of its jar, and begins with nothing read; the log is in
# build/demo/app.log. A 4B model is not deterministic: each step looks at what came back before it says something about it,
# says so if it came out differently, and stops if it lacks what it needs.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8122
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
PROJECT=$(sed -n 's/^name: *//p' "$MODULE/compose.yaml")
ALL_STEPS="up plain read vera file vera ask vera latest read mina exception record read rosa ask rosa sizes
  self-tidy read hugh tidy desk settle forget-note forget again kept"
STEPS="up plain read file ask latest exception record sizes self-tidy tidy desk settle forget-note forget again kept down"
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

says() { # file words: does the answer in the file have one of them?
  jq -e --arg w "$2" '.text | test($w; "i")' "$1" >/dev/null
}

is_known() { jq -e .known "$1" >/dev/null; } # file

subject() { # customer subject [day]: its lines in the file
  get "/customers/$1/file${3:+?on=$3}" | jq -r --arg s "$2" \
    '.text | split("\n") | (index(map(select(startswith($s + ",")))[0])) as $i | .[$i], (.[$i+1:] | .[:([.[] | startswith("  ")] | index(false)) // length] | .[])' | indent
}

knows() { # customer subject: the number of its current fact, or "null"
  get "/customers/$1/file" | jq -r --arg s "$2" '(.file.day) as $d
    | [.file.facts[] | select(.subject == $s and .sentence != null and .begins <= $d and (.ends == null or .ends > $d))][0].id // null'
}

now_says() { # customer subject words: does its current fact have one of them?
  get "/customers/$1/file" | jq -e --arg s "$2" --arg w "$3" '(.file.day) as $d | any(.file.facts[]; .subject == $s
    and .sentence != null and .begins <= $d and (.ends == null or .ends > $d) and (.sentence.text | test($w; "i")))' >/dev/null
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

postgres() { docker compose -f "$MODULE/compose.yaml" ps -aq postgres 2>/dev/null; } # whoever started it

step_up() { # always builds and starts the code in this worktree: what an older jar shows would be wrong
  say "up: build and start the app, with six customers and nothing read"
  stop_app
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer on ${OLLAMA##*@}. Start it in another terminal: ollama serve"; exit 1; } # its password isn't shown
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(json --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  docker version >/dev/null 2>&1 || { note "Docker doesn't answer. Start it first."; exit 1; }
  local other; other=$(docker ps -q --no-trunc --filter label=com.docker.compose.project="$PROJECT")
  if [[ -n $other && $other != "$(cat "$DEMO/postgres.id" 2>/dev/null)" ]]; then
    note "A Postgres of $PROJECT runs already, and no \"up\" of this checkout started it: another checkout's, or bootRun's. Stop it there first."
    exit 1
  fi
  docker compose -f "$MODULE/compose.yaml" up -d --wait >"$DEMO/compose.log" 2>&1 \
    || { note "Postgres didn't start:"; tail -5 "$DEMO/compose.log" | indent; exit 1; }
  postgres >"$DEMO/postgres.id" # for "down"
  (cd "$ROOT" && ./gradlew -q :core-concepts:memory:bootJar)
  rm -f "$DEMO"/*.json "$DEMO"/*.txt # answers and choices of an earlier demo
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
  # The app's own day: it starts on 1 December, and goes on from there if an earlier app ran past midnight (UTC).
  note "$BASE, with $MODEL on Ollama $version. Today is $(get /customers/vera/file \
    | jq -r '.file.day | strptime("%Y-%m-%d") | mktime | strftime("%d %B %Y") | ltrimstr("0")')."
}

# ── Episode 1 ─────────────────────────────────────────────────────────

step_plain() {
  say "plain: an assistant that keeps notes. The model writes down what seems worth remembering"
  post /plain-notes/vera/reading '{}' "$DEMO/notes-vera.json"
  note "What it wrote down about getting in, from ten messages of a year:"
  jq -r '.notes[] | select(test("key|code|ada|flowerpot"; "i")) | "- " + .' "$DEMO/notes-vera.json" | indent
  ask vera "What do I need to get into the building?" PLAIN_NOTES
  local answer=$DEMO/vera-PLAIN_NOTES.json
  if says "$answer" "4417" && says "$answer" "ada|number 9"; then
    note "It has the code of the new street door, 4417, and Ada beside it. She lives in the street that Vera left on 1 October."
  elif says "$answer" "4417"; then
    note "This time it has the code of the new street door, 4417: there is no failure to see."
  elif says "$answer" "ada|number 9"; then
    note "Ada lives in the street that Vera left on 1 October. The new street door has a code, 4417."
  else
    note "This time it doesn't name Ada. It doesn't give the code of the new street door either: that is 4417."
  fi
}

step_read() { # customer
  say "read $1: the model describes each sentence, code decides what it changes"
  post "/customers/$1/reading" '{}' "$DEMO/reading-$1.json"
  jq -r '.filed[] | select(.effect != "NOTHING") | "\(.finding.sentence.on)  \(.finding.subject)  \(.effect | ascii_downcase | gsub("_"; " ")): \"\(.finding.sentence.text)\""' \
    "$DEMO/reading-$1.json" | indent
  note "$(jq '.filed | length' "$DEMO/reading-$1.json") sentences looked at, $(get "/runs/$(jq -r .runId "$DEMO/reading-$1.json")" \
    | jq -r '"\(.totals.calls) model calls, $\(.totals.costUsd * 1000000 | round / 1000000) (a shadow price)"')"
  local ended; ended=$(get /desk | jq --arg c "$1" '[.[] | select(.customer == $c) | .endings[]] | length')
  if ((ended > 0)); then note "Facts that ended an older one: $ended. They stay on the desk's list (GET /desk) until a person has looked."; fi
  if jq -e 'any(.filed[]; .effect == "NEW_FACT" and .finding.subject == "ADDRESS" and (.finding.sentence.text | contains("went to the school")))' \
    "$DEMO/reading-$1.json" >/dev/null; then
    note "One is misread: Mina's new piano is taken for a new address. One click on that list, \"strike\", takes it back, with all that it ended."
  fi
}

step_file() { # customer
  say "file $1: what holds today, what no longer does, and since when"
  need_read "$1"
  subject "$1" ADDRESS
  subject "$1" ACCESS
  get "/customers/$1/file" | jq -r '.notes[]' | indent
  note "The other five subjects look the same: GET /customers/$1/file has them all."
  note "Places are houses: 1 is the first we heard of, and each move adds one. A key belongs to a house, so it ends when the next house begins, even if nobody says a word about the key."
}

step_ask() { # customer
  say "ask $1: the same question to the file"
  need_read "$1"
  case $1 in
    vera)
      ask vera "What do I need to get into the building?" FILE
      if says "$DEMO/vera-FILE.json" "ada|number 9|flowerpot"; then
        note "This time the answer names an old key. Right would be the code of the new street door alone, 4417."
      elif says "$DEMO/vera-FILE.json" "4417"; then note "That is the code of the house where the piano stands today."
      else note "This time it isn't the code of the new street door, 4417. \"file vera\" shows what the model had to read."; fi
      note "And without any file: all that Vera wrote, with its dates, in one careful prompt."
      ask vera "What do I need to get into the building?" WHOLE_RECORD
      if says "$DEMO/vera-WHOLE_RECORD.json" "4417" && ! says "$DEMO/vera-WHOLE_RECORD.json" "ada|number 9|flowerpot"; then
        note "The dated record gets this one right too. It has the dates, and it is told that a later line counts; plain notes have neither."
      else note "This time the dated record doesn't give 4417 alone."; fi ;;
    rosa)
      subject rosa PITCH
      ask rosa "What pitch does Rosa want?" FILE
      if is_known "$DEMO/rosa-FILE.json"; then note "This time that is wrong: Rosa has never said."
      else note "Rosa has never said, and that is the answer."; fi ;;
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
  if says "$DEMO/mina-LATEST_WINS.json" "evening"; then
    note "This time the evenings are in the answer: there is no failure to see."
  elif says "$DEMO/mina-LATEST_WINS.json" "morning"; then
    note "The summer is over. Nobody has corrected anything, and the evenings are gone."
  else
    note "Right would be: evenings after six. The summer is over."
  fi
}

step_exception() {
  say "exception: the same day and the same question, to the file"
  need_read mina
  subject mina TIMES 2026-09-05
  ask mina "What time of day suits her?" FILE 2026-09-05
  if says "$DEMO/mina-FILE.json" "evening" && ! says "$DEMO/mina-FILE.json" "morning"; then
    note "Evenings after six: the summer's exception has ended nothing."
  else
    note "This time that isn't right: it should be evenings after six, and no mornings."
  fi
}

# ── Episode 3 ─────────────────────────────────────────────────────────

step_record() {
  say "record: no memory at all. Everything Rosa wrote goes into one careful prompt"
  ask rosa "What pitch does Rosa want?" WHOLE_RECORD
  if ! is_known "$DEMO/rosa-WHOLE_RECORD.json"; then
    note "Rosa has never said, and this time the prompt says so: there is no failure to see."
  elif says "$DEMO/rosa-WHOLE_RECORD.json" "442"; then
    note "Rosa has never said. It is her cousin who plays at 442, and Rosa finds it too bright."
  else
    note "Rosa has never said. This time it isn't her cousin's 442, but it isn't \"not known\" either."
  fi
}

step_sizes() {
  say "sizes: what each of the two answers has cost"
  local version
  for version in WHOLE_RECORD FILE; do
    [[ -f $DEMO/rosa-$version.json ]] || { note "Run \"record\" and \"ask rosa\" first."; exit 1; }
    get "/runs/$(jq -r .runId "$DEMO/rosa-$version.json")" | jq -r --arg v "$version" \
      '.trace[-1].data | "\($v): \(.inputTokens) tokens read, \(.outputTokens) written, \(.latencyMs / 100 | round / 10) s"' | indent
  done
  note "The record grows with every message; the file has an upper limit. Reading Rosa's messages into it took $(get \
    "/runs/$(jq -r .runId "$DEMO/reading-rosa.json")" | jq -r .totals.calls) calls, once."
  note "Rosa is one question. On the 64 unseen ones in the README, the record did as well as the file with this model, and better with a stronger one."
}

# ── Episode 4 ─────────────────────────────────────────────────────────

step_self-tidy() {
  say "self-tidy: the agent that keeps notes tidies them up"
  note "January: \"only Tuesdays work for me\". April: \"it has to be Saturdays from here on\"."
  post /plain-notes/hugh/reading '{}' "$DEMO/notes-hugh.json"
  note "Its notes about his days, before:"
  jq -r '.notes[] | select(test("tuesday|saturday|job"; "i")) | "- " + .' "$DEMO/notes-hugh.json" | indent
  ask hugh "Which day suits him?" PLAIN_NOTES
  local answer=$DEMO/hugh-PLAIN_NOTES.json before=other
  if says "$answer" tuesday && ! says "$answer" saturday; then before=tuesdays; fi
  post /plain-notes/hugh/tidying '{}' "$DEMO/tidied-hugh.json"
  note "And after:"
  jq -r '.notes[] | select(test("tuesday|saturday|job"; "i")) | "- " + .' "$DEMO/tidied-hugh.json" | indent
  local days; days=$(jq -r '.notes[]' "$DEMO/tidied-hugh.json")
  if ! grep -qi saturday <<<"$days"; then
    note "GONE: since April it's Saturdays, and the notes have lost them."
  elif grep -qi tuesday <<<"$days" && grep -qiE \
    '(previous|former|earlier)[a-z]*[^.;()]*saturday|saturday[^.;()]*(outdated|out of date|removed|no longer)' <<<"$days"; then
    note "TURNED ROUND: since April it's Saturdays. The notes now say that Saturdays are what is out of date."
  else
    note "NEITHER: this time Saturdays are neither gone nor called out of date."
  fi
  ask hugh "Which day suits him?" PLAIN_NOTES
  if says "$answer" saturday && ! says "$answer" tuesday; then
    note "That is right this time: there is no failure to see in the answer."
  elif says "$answer" tuesday && ! says "$answer" saturday; then
    note "Wrong: since April it's Saturdays."
    if [[ $before == tuesdays ]]; then
      note "The model said so before the pass too, but then the right line still stood in the notes."
    fi
  else
    note "Right would be Saturdays, and nothing else."
  fi
  note "The old notes are overwritten, and nobody was asked."
}

step_tidy() {
  say "tidy: a pass over the file. It may point at a sentence, and can't write one"
  need_read hugh
  subject hugh TIMES
  local before; before=$(get /customers/hugh/file | jq .text)
  post /customers/hugh/tidying '{}' "$DEMO/tidying.json"
  if [[ $(get /customers/hugh/file | jq .text) != "$before" ]]; then
    note "The file has changed. That must not happen."
    exit 1
  fi
  note "The pass is over, and the file is word for word as it was before."
  ask hugh "Which day suits him?" FILE
  if says "$DEMO/hugh-FILE.json" saturday && ! says "$DEMO/hugh-FILE.json" tuesday; then
    note "Saturdays: no pass can rewrite that."
  else
    note "This time the answer isn't Saturdays alone, though the file has them."
  fi
  jq -r '"It read \(.report.looked) sentences that nothing in the file points at, and points at \(.report.pointed | length):",
    (.report.pointed[] | "  \(.subject): \"\(.sentence.text)\"")' "$DEMO/tidying.json" | indent
  if jq -e 'any(.report.pointed[]; .sentence.text | contains("6158"))' "$DEMO/tidying.json" >/dev/null; then
    note "That is all it may do. The gate's new code, 6158, was missed at the first reading. Now it waits for a person."
  elif now_says hugh ACCESS 6158; then
    note "This time 6158 isn't among them: the file has had it since the messages were read."
  else
    note "This time 6158, the gate's new code, isn't among what it found."
  fi
}

step_desk() {
  say "desk: the list of what waits for a person. Here, what it has about the gate"
  need_read hugh
  local all; all=$(get /desk | jq '[.[] | select(.customer == "hugh") | .endings[], .remarks[], .stranded[]] | length')
  if get /desk | jq -e 'any(.[] | select(.customer == "hugh") | .remarks[]; .remark.sentence.text | contains("6158"))' >/dev/null; then
    get /desk | jq -r '.[] | select(.customer == "hugh") | .remarks[] | select(.remark.sentence.text | contains("6158"))
      | "not settled: remark \(.remark.id), \(.remark.subject), \"\(.remark.sentence.text)\"",
        (.facts[] | "      beside: \"\(.sentence.text)\"")' | indent
    note "Hugh has $((all - 1)) more entries there: GET /desk."
    return
  fi
  note "Nothing about 6158 this time. All that waits:"
  get /desk | jq -r '.[] | select(.customer == "hugh")
    | (.endings[] | "ended, please look: fact \(.fact.id), \(.fact.subject), \"\(.fact.sentence.text)\"",
        (.ended[] | "      it ended \(.subject): \"\(.sentence.text // "(forgotten)")\"")),
      (.remarks[] | "not settled: remark \(.remark.id), \(.remark.subject), \"\(.remark.sentence.text)\"",
        (.facts[] | "      beside: \"\(.sentence.text)\"")),
      (.stranded[] | "opens nothing: fact \(.fact), \(.subject) at place \(.place), which no address tells: \"\(.sentence.text)\""),
      (.places[] | "place \(.number) since \(.startsOn): \"\(.address)\"\(if .struck then " (struck)" else "" end)")' | indent
}

step_settle() {
  say "settle: Judith reads it. That is the gate, and not the address"
  need_read hugh
  local remark; remark=$(get "/customers/hugh/file" \
    | jq -r '[.file.remarks[] | select(.sentence.text | contains("6158"))][0].id // empty')
  if [[ -z $remark ]]; then # the next episode doesn't need it
    note "Nothing points at 6158 as a remark this time, so there is nothing to settle. The file as it is:"
    subject hugh ACCESS
    return
  fi
  post "/remarks/$remark/settle" "$(json --argjson saw "$(knows hugh ACCESS)" '{saw: $saw, subject: "ACCESS", place: 1}')" \
    "$DEMO/settled.txt"
  subject hugh ACCESS
  ask hugh "What is the gate code?" FILE
  if ! says "$DEMO/hugh-FILE.json" 6158; then note "This time the answer isn't 6158, though the file has it."; fi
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
  if says "$DEMO/hugh-PLAIN_NOTES.json" "2290|6158"; then note "It was deleted, and it is back."
  elif jq -e 'any(.notes[]; test("2290|6158"))' "$DEMO/notes-hugh.json" >/dev/null; then
    note "It was deleted, and it is back in the notes, though not in this answer."
  else note "This time the new notes have no code either: there is no failure to see. The messages still have it."; fi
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
  rm -f "$DEMO/kept.txt"
  local line='[.lists[] | select(.sentence.text | contains("I still type 2290"))][0]' kept=null
  case $(jq -r "$line.fate" "$DEMO/preview.json") in
    null) note "\"Funny, I still type 2290\" is on none of the lists. The click:" ;;
    GOES) note "\"Funny, I still type 2290\" is on the first list this time, so it can't stay. The click:" ;;
    *)
      kept=$(jq "$line.sentence.id" "$DEMO/preview.json")
      note "Somebody finds \"Funny, I still type 2290\" harmless, and lets it stay. The click:" ;;
  esac
  post /customers/hugh/forgetting "$(jq --argjson kept "$kept" \
    '{subject: "ACCESS", shown, stays: (.proposed + (if $kept then [$kept] else [] end) | unique)}' "$DEMO/preview.json")" \
    "$DEMO/forgotten.json"
  note "$(jq -r '"\(.stayed | length) sentences stayed, all others are deleted."' "$DEMO/forgotten.json")"
  if jq -e --argjson kept "$kept" 'any(.stayed[]; .id == $kept)' "$DEMO/forgotten.json" >/dev/null; then
    echo "$kept" >"$DEMO/kept.txt"
  fi
  subject hugh ACCESS
  ask hugh "What is the gate code?" FILE
  if [[ $(knows hugh ACCESS) != null ]]; then note "The file still has a way in. That must not happen."; exit 1; fi
  if is_known "$DEMO/hugh-FILE.json"; then
    note "The file has no way in any more. This answer rests on a sentence that stayed: only a person can see that in the lists."
  fi
}

step_again() {
  say "again: what brought the code back into the notes, tried on the file"
  [[ -f $DEMO/forgotten.json ]] || { note "Run \"demo.sh forget\" first."; exit 1; }
  note "Read Hugh's messages again:"
  post /customers/hugh/reading '{}' "$DEMO/reading-again.json"
  jq -r '"\(.filed | length) sentences filed"' "$DEMO/reading-again.json" | indent
  note "A message is read once, and the deleted sentences are in none of them any more."
  note "Send the old mail of 11 April again: \"You'll need the gate code: 2290.\""
  local body # made first: macOS's own bash 3.2 can't read an apostrophe and braces inside "$( )"
  body=$(json --arg t "You'll need the gate code: 2290." '{at: "2026-04-11", text: $t}')
  if curl -sS --fail-with-body -X POST "$BASE/customers/hugh/messages" -H 'content-type: application/json' \
    -d "$body" >"$DEMO/old-mail.json" 2>/dev/null; then
    note "It was stored. That must not happen."
    exit 1
  fi
  { jq -r '"\(.status): \(.detail)"' "$DEMO/old-mail.json" 2>/dev/null || cat "$DEMO/old-mail.json"; } | indent
  jq -e '.status == 409 and (.detail | contains("before a subject was forgotten"))' "$DEMO/old-mail.json" >/dev/null 2>&1 \
    || { note "It was refused for another reason, so this shows nothing about forgetting."; exit 1; }
  if [[ $(knows hugh ACCESS) != null ]]; then note "The file has a way in again. That must not happen."; exit 1; fi
  ask hugh "What is the gate code?" FILE
  if is_known "$DEMO/hugh-FILE.json"; then
    note "The file has no way in. This answer rests on a sentence that stayed."
  else note "It was deleted, and it stays deleted."; fi
}

step_kept() {
  say "kept: the sentence that was let stay has a code in it. Somebody files it as the way in"
  [[ -f $DEMO/forgotten.json ]] || { note "Run \"demo.sh forget\" first."; exit 1; }
  [[ -f $DEMO/kept.txt ]] || { note "This time \"I still type 2290\" didn't stay, so there is nothing to file."; return; }
  local kept; kept=$(cat "$DEMO/kept.txt")
  note "POST /customers/hugh/facts: point ACCESS at sentence $kept"
  if curl -sS --fail-with-body -X POST "$BASE/customers/hugh/facts" -H 'content-type: application/json' \
    -d "$(json --argjson s "$kept" '{subject: "ACCESS", sentence: $s, place: 1}')" >"$DEMO/refused.json" 2>/dev/null; then
    note "It was filed. That must not happen."
    exit 1
  fi
  { jq -r '"\(.status): \(.detail)"' "$DEMO/refused.json" 2>/dev/null || cat "$DEMO/refused.json"; } | indent
  if jq -e '.status == 409 and (.detail | endswith("said_after_the_forget"))' "$DEMO/refused.json" >/dev/null 2>&1; then
    note "That is the seal, in the database: on this subject, no fact can rest on a sentence from before the click."
  else
    note "It was refused for another reason, so this shows nothing about the seal."
    exit 1
  fi
}

step_down() {
  say "down: stop the app and the Postgres that this checkout's \"up\" started"
  stop_app
  [[ -s $DEMO/postgres.id ]] || { note "No \"up\" of this checkout has started a Postgres: nothing else to stop."; return; }
  docker version >/dev/null 2>&1 || { note "Docker doesn't answer, so its Postgres is left as it is."; exit 1; }
  if [[ $(postgres) == "$(cat "$DEMO/postgres.id")" ]]; then
    docker compose -f "$MODULE/compose.yaml" down >"$DEMO/compose.log" 2>&1 \
      || { note "Postgres didn't stop:"; tail -5 "$DEMO/compose.log" | indent; exit 1; }
  else
    note "The Postgres that it started is gone already. One that somebody else started is left alone."
  fi
  rm -f "$DEMO/postgres.id"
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
