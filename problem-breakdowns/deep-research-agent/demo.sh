#!/usr/bin/env bash
# The deep research agent, end to end, against a real model. Three videos; everything about lamps in them is invented:
#   1 one-prompt-october october page        three independent sources, and all of them are one press release
#   2 careful-crime one-prompt-crime crime moths   a finding that its own publisher took back
#   3 alone propose list                     what nobody looked for, and how a report can say so
#
#   ollama serve                                                  # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   problem-breakdowns/deep-research-agent/demo.sh                # every step, in order
#   problem-breakdowns/deep-research-agent/demo.sh up october     # or name the steps: each works alone after up
#   problem-breakdowns/deep-research-agent/demo.sh down           # stops the app and Postgres; never run by default
#
# `up` always builds this checkout's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# DEMO_MODEL=haiku demo.sh up ...   asks Claude Haiku 5.5 instead: real money, and it needs ANTHROPIC_API_KEY.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8126
PROJECT=asd-deep-research-agent
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
ALL_STEPS="up one-prompt-october october page careful-crime one-prompt-crime crime moths alone propose list table"
OCTOBER=2026-10-12
MARCH=2027-03-01
TOWN="Should Hollinmere replace its old street lights with LED lights?"
mkdir -p "$DEMO"

SAVING='{"text": "We want to replace our sodium street lights with LED ones. How many percent less electricity will the street lighting use?", "kind": "PERCENT", "words": ["street", "road"]}'
CRIME='{"text": "Is there less crime in streets that have been given white LED lights?", "kind": "YES_NO", "words": ["crime", "offence", "theft", "burglar"]}'
MOTHS='{"text": "Are there fewer moths around white LED street lights than around sodium ones?", "kind": "YES_NO", "words": ["moth", "insect"]}'
CLERKS_LIST='[{"text": "Do white LED street lights lower the number of offences?", "kind": "YES_NO", "words": ["crime", "offence", "theft", "burglar"]},
  {"text": "Do residents complain less about warm white LED street lights than about cold white ones?", "kind": "YES_NO", "words": ["warm", "kelvin"]},
  {"text": "By how many percent does a town'"'"'s street lighting use less electricity after changing from sodium lights to LED lights?", "kind": "PERCENT", "words": ["street", "road"]},
  {"text": "Do LED street lights last as long as their makers say?", "kind": "YES_NO", "words": ["last", "life", "year"]}]'

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '%s\n' "$*" | fold -s -w 107 | sed 's/^/   /'; }
get()  { curl -sS --fail-with-body -m 10 "$BASE$1"; }

post() { # path body: prints the answer; if it fails, the reason goes on screen
  local answer; answer=$DEMO/answer.json
  curl -sS --fail-with-body -m 300 -X POST "$BASE$1" -H 'content-type: application/json' -d "$2" >"$answer" && { cat "$answer"; return; }
  note "The app says: $(jq -r '.detail // .error // .' "$answer" 2>/dev/null || true)" >&2
  return 1
}

start_report() { # version day list: sets REPORT and RUN
  local started; started=$(post /reports "$(jq -n --arg v "$1" --arg on "$2" --argjson q "$3" --arg asks "$TOWN" \
    '{asks: $asks, on: $on, since: "2018-01-01", sold: "street lights", version: $v, questions: $q}')") || exit 1
  REPORT=$(jq -r .report <<<"$started"); RUN=$(jq -r .run <<<"$started")
}

finished() { # waits until the report has ended, and prints it
  local report
  while report=$(get "/reports/$REPORT") && grep -qx 'still working' <<<"$report"; do sleep 0.3; done
  printf '%s\n' "$report"
}

report() { # version day list
  start_report "$1" "$2" "$3"
  finished
}

# ── The app and its database ─────────────────────────────────────────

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

compose() { POSTGRES_PASSWORD=research docker compose -f "$MODULE/compose.yaml" "$@"; }

database_is_ours() { # another checkout's Postgres has the same name and port: it isn't ours to use or to stop
  local file; file=$(docker compose ls -a --format json | jq -r --arg p "$PROJECT" '.[] | select(.Name == $p) | .ConfigFiles')
  [[ -z $file || $file == "$MODULE/compose.yaml" ]] && return
  note "Another checkout's Postgres has the name $PROJECT: $file"
  return 1
}

check_ollama() {
  OLLAMA_VERSION=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer. Start it in another terminal: ollama serve${OLLAMA_BASE_URL:+. Or is OLLAMA_BASE_URL wrong?}"; exit 1; }
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
}

step_up() { # always builds and starts the code in this checkout: numbers from an older jar would be wrong
  say "up: build and start the app, and its Postgres"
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
    :problem-breakdowns:deep-research-agent:bootJar :problem-breakdowns:deep-research-agent:printJavaLauncher)
  cp "$MODULE/build/libs/deep-research-agent.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  database_is_ours || exit 1
  compose up -d --wait --wait-timeout 90 >"$DEMO/compose.log" 2>&1 \
    || { note "Postgres didn't start. Is Docker running? The end of build/demo/compose.log:"; tail -5 "$DEMO/compose.log" | sed 's/^/   | /'; exit 1; }
  (cd "$DEMO"
   [[ $provider == anthropic ]] || unset ANTHROPIC_API_KEY
   unset ANT_API_KEY
   AGENT_MODEL_PROVIDER=$provider AGENT_CLAUDE_MODEL=claude-haiku-5-5 OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL POSTGRES_PASSWORD=research APP_PASSWORD=app \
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

step_down() {
  say "down: stop the app and Postgres"
  stop_app
  if database_is_ours; then compose down >"$DEMO/compose.log" 2>&1; fi
}

# ── Episode 1 ────────────────────────────────────────────────────────

step_one_prompt_october() {
  say "one-prompt-october: all pages in one prompt, and it is told that copies don't count"
  report ONE_PROMPT "$OCTOBER" "[$SAVING]"
}

step_october() {
  say "october: each page is read alone and asked how it knows, and code counts"
  report SOURCES "$OCTOBER" "[$SAVING]"
}

step_page() {
  say "page: one of the seven, as it was saved before the model read it"
  local id; id=$(saved_page p07)
  if [[ -z $id ]]; then
    note "No report has fetched it yet, so one is asked for first."
    report SOURCES "$OCTOBER" "[$SAVING]" >"$DEMO/october.txt"
    id=$(saved_page p07)
  fi
  get "/pages/$id"
}

saved_page() { # the last part of its address: prints the number under which it was saved last, or nothing
  compose exec -T postgres psql -U research -d research -v ON_ERROR_STOP=1 -qAt -c "select max(id) from page where url like '%/$1'"
}

# ── Episode 2 ────────────────────────────────────────────────────────

step_careful_crime() {
  say "careful-crime: one agent that searches for itself, told to look for those who take something back"
  report CAREFUL_AGENT "$OCTOBER" "[$CRIME]"
}

step_one_prompt_crime() {
  say "one-prompt-crime: the same question, the pages of two searches in one prompt"
  report ONE_PROMPT "$OCTOBER" "[$CRIME]"
}

step_crime() {
  say "crime: before a finding counts, its own publisher is asked what they have said since"
  report SOURCES "$OCTOBER" "[$CRIME]"
}

step_moths() {
  say "moths: two counted, and they contradict each other"
  report SOURCES "$MARCH" "[$MOTHS]"
}

# ── Episode 3 ────────────────────────────────────────────────────────

step_alone() {
  say "alone: one agent gets the whole question, and no list"
  note "The town asks: $TOWN"
  report ONE_AGENT "$MARCH" "[]"
  note ""
  note "The clerk's four questions, and how many of its searches hold a word for each, counted in its log:"
  searches_for "how much electricity is saved" "save saves saving savings electricity energy kwh consumption"
  searches_for "offences" "crime crimes offence offences safety theft burglary police"
  searches_for "warm or cold light" "warm cold kelvin colour color temperature glare complaint complaints annoyance"
  searches_for "how long they last" "last lasts life lifetime lifespan durability durable maintenance repair repairs failure failures guarantee warranty"
}

searches_for() { # subject, words: counted in the run's log, not asked
  note "$(printf '  %-30s %s' "$1" "$(get "/runs/$RUN" | jq --arg words "$2" '[.trace[] | select(.kind == "SEARCH")
    | [.data.words | ascii_downcase | scan("[a-z]+")] | select(any(.[]; IN(($words | split(" "))[])))] | length')")"
}

step_propose() {
  say "propose: a model proposes the questions, before any page is there. Nothing is searched"
  note "The town asks: $TOWN"
  echo
  local proposed; proposed=$(post /questions "$(jq -n --arg asks "$TOWN" '{asks: $asks}')") || exit 1
  jq -r '.questions[] | "\(.heading):\n  \(.text)\n  a page that answers it has one of these words: \(.words | join(", "))"' <<<"$proposed" \
    | sed 's/^/   /'
  echo
  note "The clerk wants to know about these four. Is there a question for each?"
  local subject words
  while IFS='|' read -r subject words; do
    if jq -e --arg w "$words" 'any(.questions[].text; test($w; "i"))' <<<"$proposed" >/dev/null; then note "  $subject: yes"
    else note "  $subject: no"; fi
  done <<'SUBJECTS'
electricity|electric|energy|cost|sav
crime|crime|offen[cs]e|theft|burglar
warm or cold light|warm|cold|colou?r|glare
how long they last|last|repair
SUBJECTS
  note "Nothing is asked until the clerk has sent a list: see the next step."
}

step_list() {
  say "list: the clerk's list. Each question is searched, in this order, and is shown as soon as it is finished"
  start_report SOURCES "$MARCH" "$CLERKS_LIST"
  local report nr=1 last; last=$(jq length <<<"$CLERKS_LIST")
  get "/reports/$REPORT" | sed -n '1,/^This report looked/p'
  while ((nr <= last)); do
    report=$(get "/reports/$REPORT")
    if grep -q "^$nr\. " <<<"$report"; then
      echo
      awk -v from="$nr." '/^[0-9]+\. / {on = ($1 == from)} /^still working$/ {on = 0} on' <<<"$report" | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}'
      nr=$((nr + 1))
    elif ! grep -qx 'still working' <<<"$report"; then
      break # the run ended before this question: the list says so
    else
      sleep 0.3
    fi
  done
  echo
  finished | sed -n '1,/^This report looked/p'
}

step_table() {
  say "table: 24 questions by others, on three models"
  local tables; tables=("$MODULE"/exam/exam-qwen*-table.txt "$MODULE"/exam/exam-claude*-table.txt "$MODULE"/exam/sonnet/*-table.txt)
  [[ -e ${tables[0]} && -e ${tables[1]} && -e ${tables[2]} ]] || { note "The exam hasn't been sat yet."; return; }
  awk '
    /^exam: / { sub(/, commit.*/, ""); sub(/^exam: /, ""); head = $0; n = 0; prices = "" }
    head && /^(One|The same|This module).* [0-9.]+ +[0-9]+\/[0-9]+ +[0-9]+$/ {
      name[++n] = substr($0, 1, 27); sub(/ +$/, "", name[n]); split(substr($0, 28), cell, " ")
      right[n] = cell[1]; silent[n] = cell[2]; calls[n] = cell[8] }
    /^Price: /, /^Calls, / { prices = prices " " $0 }
    head && /^Calls, / {
      gsub(/ +/, " ", prices)
      printf "%s%s\n%-30s%-8s%-29s%-8s%s\n", (blocks++ ? "\n" : ""), head, "", "right", "wrong, and nothing says so", "calls", "price"
      for (i = 1; i <= n; i++) {
        price = substr(prices, index(prices, name[i] " $") + length(name[i]) + 1); sub(/[, ].*/, "", price)
        printf "%-30s%-8s%-29s%-8s%s\n", name[i], right[i], silent[i], calls[i], price }
      head = "" }
    /^By the key, / { sub(/^By the key, of/, "Of"); print }' "${tables[@]}"
  printf '\n%s\n%s\n' "Calls and price are for one question. Every column, and every answer that wasn't right:" \
    "  ./gradlew -q :problem-breakdowns:deep-research-agent:examTable      (Sonnet: add --args=exam/sonnet)"
}

# shellcheck disable=SC2086 # the list is meant to be split into words
[[ $# -gt 0 ]] || set -- $ALL_STEPS
for step in "$@"; do
  [[ " $ALL_STEPS down " == *" $step "* ]] || { note "There is no step \"$step\". The steps are: $ALL_STEPS down"; exit 1; }
done
for step in "$@"; do
  if [[ $step != up && $step != down && $step != table ]] && ! { our_app >/dev/null && curl -s -m 5 -o /dev/null "$BASE"; }; then
    note "This checkout's app isn't running: run demo.sh up first. If something else answers on $BASE, it isn't ours."
    exit 1
  fi
  "step_${step//-/_}"
done
