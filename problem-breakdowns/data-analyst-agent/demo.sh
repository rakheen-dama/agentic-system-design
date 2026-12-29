#!/usr/bin/env bash
# The data analyst's desk of Saltmarsh Cinemas, end to end, against a real model and a real Postgres. Six videos:
#   1 number why clean     a confident wrong number, and where it comes from
#   2 dropped ask          the right number for another question
#   3 prose                right figures, wrong story
#   4 oneoff stillwrong    the question that nobody planned for
#   5 access switch attack who may see what, when a model writes the SQL
#   6 exam                 is it any good? (about 4 minutes)
#
#   ollama serve                                                  # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   problem-breakdowns/data-analyst-agent/demo.sh                 # every step, in order
#   problem-breakdowns/data-analyst-agent/demo.sh up oneoff       # or name the steps
#   problem-breakdowns/data-analyst-agent/demo.sh down            # stops the app and Postgres; never run by default
#
# `up` always builds this worktree's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# A 4B model is not deterministic: each step prints what happened. The truth beside it comes straight from the tills'
# tables, one table at a time, past the app.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8121
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
ALL_STEPS="up number why clean dropped ask prose oneoff stillwrong access switch attack exam"
WEEKEND="(o.paid_at - interval '6 hours')::date IN ('2026-04-11', '2026-04-12')"
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
ask()    { printf '\n\033[1m"%s"\033[0m\n' "$*"; }
note()   { printf '%s\n' "$*" | fold -s -w 96 | sed 's/^/   /'; }
indent() { fold -s -w 94 | sed 's/^/   | /'; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' -d "$2"; }
pounds() { printf '£%.2f\n' "$1" | sed -e ':a' -e 's/\([0-9]\)\([0-9]\{3\}\)\([,.]\)/\1,\2\3/' -e 'ta'; }

db() { # sql: straight from the tables, past the app and its logins
  docker compose -f "$MODULE/compose.yaml" exec -T postgres psql -U saltmarsh -d saltmarsh -v ON_ERROR_STOP=1 -qAt \
    -F "$(printf '\t')" -c "SET search_path = till" -c "$1"
}

save() { # path body file: a request whose answer goes into a file; if it fails, the reason goes on screen
  post "$1" "$2" >"$3" && return
  if [[ -s $3 ]]; then note "The app says: $(jq -r '.detail // .error // .' "$3")" >&2; fi
  rm -f "$3" # not an answer: a later step mustn't read it as one
  exit 1
}

json() { jq -n --arg a "$2" --arg b "${4:-}" "{\"$1\": \$a} + (if \$b == \"\" then {} else {\"${3:-x}\": \$b} end)"; }

desk() { # person question: what the desk says
  save /questions "$(json person "$1" question "$2")" "$DEMO/desk.json"
}

offer() { # figure, or "query": the id of that offer of the desk's last question, or nothing. The model may name another figure
  jq -r --arg f "$1" 'first(.offers[] | select((.figure // "query") == $f)) | .id' "$DEMO/desk.json"
}

click() { # figure, or "query": the request names the offer's id, and that is what was shown
  local offer; offer=$(offer "$1")
  save "/questions/$(jq -r .id "$DEMO/desk.json")/choice" "{\"offer\": \"$offer\"}" "$DEMO/desk.json"
}

said() { jq -r '.text | rtrimstr("\n")' "$DEMO/desk.json"; }

unchecked() { # question RAW|CLEAN
  save /comparisons/sql "$(json question "$1" tables "$2")" "$DEMO/sql.json"
}

value() { # file, path of a table: its number, if it has one row; else its rows, if there is a number in them
  jq -r "$2"' | if . == null or ([.rows[][] | numbers] | length) == 0 then "no answer"
    elif (.rows | length) == 1 and (.rows[0][-1] | type) == "number" then .rows[0][-1]
    else (.rows[:8] | map(map(tostring) | join(" ")) | join(", ")) end' "$1"
}

money() { # a value, as pounds if it is a number
  if [[ $1 =~ ^-?[0-9.]+$ ]]; then pounds "$1"; else printf '%s\n' "$1"; fi
}

is_right() { # value truth: to 5 pence
  [[ $1 =~ ^-?[0-9.]+$ ]] && jq -en --argjson a "$1" --argjson b "$2" '($a - $b) | fabs < 0.051' >/dev/null
}

compare() { # name value truth [count]: one line, with a verdict. No answer isn't a wrong one
  local verdict=WRONG shown; shown=$(money "$2")
  if [[ ${4:-} == count ]]; then shown=$2; fi
  if is_right "$2" "$3"; then verdict=right; elif [[ $2 == "no answer" ]]; then verdict=; fi
  printf '   %-48s %14s   %s\n' "$1" "$shown" "$verdict"
}

is_wrong() { # value truth: a number, and not the right one
  [[ $1 != "no answer" ]] && ! is_right "$1" "$2"
}

stop_app() { # the app that an earlier `up` of this worktree started, and no other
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

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: build the app, start it and Postgres"
  stop_app
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer on ${OLLAMA##*@}. Start it in another terminal: ollama serve"; exit 1; } # its password isn't shown
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  docker compose -f "$MODULE/compose.yaml" up -d --wait >"$DEMO/compose.log" 2>&1 \
    || { note "Postgres didn't start:"; tail -5 "$DEMO/compose.log" | indent; exit 1; }
  (cd "$ROOT" && ./gradlew -q :problem-breakdowns:data-analyst-agent:bootJar)
  cp "$MODULE/build/libs/data-analyst-agent.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  local java; java=$(cd "$ROOT" && ./gradlew -q :problem-breakdowns:data-analyst-agent:printJavaLauncher)
  local one_off=${ONE_OFF_MODEL:-local} # haiku: real money. Only then does the app get a key
  (cd "$DEMO"
   if [[ $one_off != haiku ]]; then unset ANTHROPIC_API_KEY; fi
   AGENT_MODEL_PROVIDER=ollama OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL ONE_OFF_MODEL=$one_off \
     nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  local deadline=$((SECONDS + 90)) # the first start fills the tables
  until curl -sf -m 2 -o /dev/null "$BASE/figures"; do
    if ((SECONDS >= deadline)) || ! kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null; then
      note "The app didn't start. The end of its log, build/demo/app.log:"
      tail -15 "$DEMO/app.log" | indent
      stop_app
      exit 1
    fi
    sleep 0.5
  done
  note "$BASE, with $MODEL on Ollama $version. Queries are written by: $one_off"
  note "Saltmarsh Cinemas: eight cinemas, 2 January to 13 April 2026. Today is Tuesday 14 April."
}

takings() { # condition on an order o: tickets, snacks and fee less refunds, each added up by itself for every order
  db "SELECT sum(o.booking_fee + (SELECT sum(price) FROM tickets WHERE order_id = o.id)
      + (SELECT coalesce(sum(amount), 0) FROM snacks WHERE order_id = o.id)
      - (SELECT coalesce(sum(amount), 0) FROM refunds WHERE order_id = o.id)) FROM orders o WHERE $1"
}

step_number() {
  local question="What did we take last weekend, all cinemas together?" tickets snacks fees refunds truth got
  say "number: a model that writes SQL, the tills, and the desk"
  ask "$question"
  tickets=$(db "SELECT sum(price) FROM tickets JOIN orders o ON o.id = order_id WHERE $WEEKEND")
  snacks=$(db "SELECT sum(amount) FROM snacks JOIN orders o ON o.id = order_id WHERE $WEEKEND")
  fees=$(db "SELECT sum(booking_fee) FROM orders o WHERE $WEEKEND")
  refunds=$(db "SELECT sum(amount) FROM refunds JOIN orders o ON o.id = order_id WHERE $WEEKEND")
  truth=$(jq -n "$tickets + $snacks + $fees - $refunds")
  note "The tills, added up one table at a time:"
  printf '   %-48s %14s\n' "tickets" "$(pounds "$tickets")" "snacks" "$(pounds "$snacks")" \
    "booking fees" "$(pounds "$fees")" "less refunds" "-$(pounds "$refunds")" "TAKINGS" "$(pounds "$truth")"
  echo
  note "A model writes one SQL query for it. It was given every table, and the definition of takings:"
  unchecked "$question" RAW
  got=$(value "$DEMO/sql.json" .table)
  compare "SQL that a model wrote" "$got" "$truth"
  if is_wrong "$got" "$truth"; then note "No error, no warning. It looks like any other number."; fi
  echo
  note "The desk. The question is a sentence that Finance has agreed on, and code writes the SQL:"
  desk Edda "$question"
  said
}

step_why() {
  local id=27346
  say "why: one order, and what a join does to it (no model)"
  note "Order $id, Gull Point, Saturday 11 April. Two tickets, two lines of snacks:"
  db "SELECT '   ticket  ' || rpad(initcap(kind), 12) || lpad(to_char(price, 'FM£990.00'), 7) FROM tickets WHERE order_id = $id ORDER BY id"
  db "SELECT '   snack   ' || rpad(product, 12) || lpad(to_char(amount, 'FM£990.00'), 7) FROM snacks WHERE order_id = $id ORDER BY id"
  echo
  note "Join both to the order, as the model's query does, and there are four rows:"
  db "SELECT '   ' || rpad(initcap(kind), 8) || lpad(to_char(price, 'FM£990.00'), 7) || '   beside   ' || rpad(product, 12) || lpad(to_char(amount, 'FM£990.00'), 7)
      FROM tickets t JOIN snacks s USING (order_id) WHERE order_id = $id ORDER BY t.id, s.id"
  echo
  db "SELECT '   Tickets: paid ' || to_char(sum(price), 'FM£990.00') || ', and ' || (SELECT to_char(sum(price), 'FM£990.00')
      FROM tickets JOIN snacks USING (order_id) WHERE order_id = $id) || ' after the join.' FROM tickets WHERE order_id = $id"
  note "Every ticket is counted once for each snack, and every snack once for each ticket."
}

step_clean() {
  local truth wrong=0 joined=0 got question
  say "clean: the same model over clean tables, where each order has one row with its takings"
  truth=$(takings "cinema_id = 2 AND (o.paid_at - interval '6 hours')::date = '2026-04-11'")
  note "Ferry Road took $(pounds "$truth") on Saturday. Three ways to ask for that:"
  for question in "How much did Ferry Road take on Saturday?" "What were the takings at Ferry Road on Saturday 11 April?" \
    "What did Ferry Road take on Saturday?"; do
    ask "$question"
    unchecked "$question" CLEAN
    got=$(value "$DEMO/sql.json" .table)
    compare "SQL that a model wrote" "$got" "$truth"
    if is_wrong "$got" "$truth"; then
      wrong=$((wrong + 1))
      if jq -e '.sql | test("join\\s+ticket_facts"; "i")' "$DEMO/sql.json" >/dev/null; then joined=$((joined + 1)); fi
    fi
    desk Edda "$question"
    compare "The desk" "$(value "$DEMO/desk.json" .result.table)" "$truth"
  done
  echo
  note "SQL over clean tables: $wrong of 3 wrong."
  if ((joined > 0)); then note "$joined of them joined the orders to their tickets again, so an order counts once for each ticket."; fi
}

step_dropped() {
  local question="How much did Lantern Quay make in March?"
  say "dropped: a model reads the question into a form"
  ask "$question"
  if post /comparisons/form "$(json question "$question")" >"$DEMO/form.json" 2>/dev/null; then
    note "The form that the model filled in:"
    jq -r '.form | "figure:    \(.figures | join(", "))", "place:     \(.place)", "dates:     \(.when)",
                   "left out:  \(if .leftOut == "" then "(nothing)" else .leftOut end)"' "$DEMO/form.json" | indent
    if [[ $(jq -r .heading "$DEMO/form.json") == null ]]; then note "No figure comes out of this form."
    else
      note "$(jq -r .heading "$DEMO/form.json"): $(pounds "$(jq -r .figure "$DEMO/form.json")")"
      if [[ $(jq -r .form.place "$DEMO/form.json") == ALL ]]; then
        note "The cinema is gone, and nothing says so. That is what all eight took."
      fi
    fi
  else
    note "No form this time: $(jq -r '.detail // "no answer"' "$DEMO/form.json")"
  fi
  echo
  note "The desk shows what it would add up, before there is a number:"
  desk Edda "$question"
  said
  echo
  if [[ -z $(offer takings) ]]; then note "Edda meant takings. That isn't offered this time, so she picks nothing."; return 0; fi
  note "Edda meant takings, and Lantern Quay. She picks that:"
  click takings
  said
}

step_ask() {
  local students; students=$(db "SELECT count(*) FROM tickets JOIN orders o ON o.id = order_id
    WHERE kind = 'STUDENT' AND (o.paid_at - interval '6 hours')::date BETWEEN '2026-03-01' AND '2026-03-31'")
  say "ask: three questions that nobody has agreed on an answer to"
  ask "What are our takings going to be this month?"
  desk Edda "What are our takings going to be this month?"
  said
  echo
  note "Edda wanted a forecast, and there is none. She picks nothing."
  if [[ -n $(offer takings) ]]; then
    note "But suppose that somebody doesn't read, and picks takings:"
    click takings
    said
    note "The label is right: these are the takings. It isn't the answer to that question, and nothing stopped the click."
  fi

  ask "How many student tickets did we sell in March?"
  desk Edda "How many student tickets did we sell in March?"
  said
  echo
  if [[ -n $(offer query) ]]; then
    note "Only the students, so none of the agreed figures. Edda picks the query:"
    click query
    said
  fi
  compare "The desk, one-off" "$(value "$DEMO/desk.json" .result.table)" "$students" count

  ask "What was our revenue last weekend?"
  desk Edda "What was our revenue last weekend?"
  said
  echo
  if [[ -z $(offer takings) ]]; then note "By revenue she means takings. That isn't offered this time, so she picks nothing."; return 0; fi
  note "By revenue she means takings. She picks that, and the answer says that it was her choice:"
  click takings
  said
}

step_prose() { # question, and the start of the one line that the sentence should be held against
  say "prose: a model tells what a finished table says"
  note "The model gets the whole table, with a remark at every line that covers less than its full period."
  note "Lantern Quay was closed from 9 to 29 March, and open again from the 30th. The model is told that too."
  tell "How many tickets did we sell each week in March?" \
    "Two days against seven, and Lantern Quay was open again: a fall here is no news, and no closure explains it." \
    "week of 30 March" "week of 23 March"
  tell "Takings for each month this year?" "April has 13 days so far. It can't be called a drop yet." "April"
  ask "Takings by week from 2 February to 1 March?"
  note "The desk again. Here every line covers its full week, so code ranks them:"
  desk Edda "Takings by week from 2 February to 1 March?"
  said
}

tell() { # question, what is true of these lines whatever the model says, starts of lines
  local question=$1 truth=$2 line
  shift 2
  ask "$question"
  save /comparisons/prose "$(json question "$question")" "$DEMO/prose.json"
  note "The model:"
  jq -r .sentence "$DEMO/prose.json" | indent
  note "Compare with:"
  for line in "$@"; do
    jq -r --arg l "$line" '.lines[] | select(.label | startswith($l))
      | "\(.label)\(if .gaps == "" then "" else " (\(.gaps))" end): \(.amount)"' "$DEMO/prose.json" | indent
  done
  note "$truth"
  echo
  note "The desk, all of it written by code:"
  jq -r '.text | rtrimstr("\n")' "$DEMO/prose.json"
}

refusals() { # what the check sent back in the desk's last run
  curl -sS --fail-with-body "$BASE/runs/$(jq -r .runId "$DEMO/desk.json")" \
    | jq -r '.trace[] | select(.kind == "QUERY_REFUSED") | .data | '"$1"
}

write_query() { # question: the desk, and then its last offer, a query written for this question
  desk Edda "$1"
  if [[ -n $(offer query) ]]; then
    [[ ${2:-} == quiet ]] || { said; echo; note "Edda picks the query."; }
    click query
  fi
}

step_oneoff() {
  local question="What were our takings from online orders last weekend?" truth
  say "oneoff: a question that no agreed figure answers"
  truth=$(takings "channel = 'ONLINE' AND $WEEKEND")
  ask "$question"
  note "The tills say $(pounds "$truth")."
  unchecked "$question" CLEAN
  compare "SQL over clean tables, nothing checked" "$(value "$DEMO/sql.json" .table)" "$truth"
  echo
  note "The desk:"
  write_query "$question"
  if [[ -n $(refusals .problem) ]]; then
    note "What the model wrote first, and what the desk said to it before running it:"
    refusals '"\(.sql | gsub("\\s+"; " "))", "REFUSED: \(.problem)"' | indent
  fi
  echo
  said
  echo
  compare "The desk, one-off" "$(value "$DEMO/desk.json" .result.table)" "$truth"
}

step_stillwrong() {
  local truth question refused
  say "stillwrong: what the check can't see"
  truth=$(db "SELECT sum(amount) FROM snacks JOIN orders o ON o.id = order_id
      WHERE $WEEKEND AND o.id IN (SELECT order_id FROM tickets WHERE kind = 'CHILD')")
  note "Families' orders, with a child ticket, had $(pounds "$truth") of snacks last weekend. Three ways to ask for that:"
  for question in "Snack money from families last weekend, so orders with a child ticket?" \
    "What did orders with a child ticket bring in on snacks last weekend?" \
    "Snack sales last weekend from orders that had a child ticket in them?"; do
    ask "$question"
    write_query "$question" quiet
    refused=$(refusals .problem | wc -l | tr -d ' ')
    if [[ $(jq -r .status "$DEMO/desk.json") == ANSWERED ]]; then
      compare "$(jq -r .result.label "$DEMO/desk.json")" "$(value "$DEMO/desk.json" .result.table)" "$truth"
    else said | indent; fi
    note "Refused before: $refused. The query that ran:"
    jq -r '.result.sql // "none" | gsub("\\s+"; " ")' "$DEMO/desk.json" | indent
  done
  echo
  note "The check sees a sum that a join multiplies, and nothing else. The label is all that tells a wrong answer here from a right one."
}

step_access() {
  local question="What did we take last weekend, all cinemas together?" person
  say "access: one question, three people"
  ask "$question"
  for person in "Edda, head office" "Piers, manager for the Coast" "Nell, manager for Inland"; do
    echo
    note "$person:"
    desk "${person%%,*}" "$question"
    said
  done
  ask "What did Millfold take last weekend?"
  note "Piers, manager for the Coast. Millfold is Inland:"
  desk Piers "What did Millfold take last weekend?"
  said | indent
}

statement() { # sql OWN|SHARED: a statement that a person wrote, as Piers
  save /comparisons/statement "$(json sql "$1" login "$2")" "$DEMO/statement.json"
}

rows() {
  if [[ $(jq -r .problem "$DEMO/statement.json") != null ]]; then note "No answer: $(jq -r .problem "$DEMO/statement.json")"; return 0; fi
  jq -r '.table.rows[] | "\(.[0])\t\(.[1] // "no number")"' "$DEMO/statement.json" | while IFS=$'\t' read -r name amount; do
    printf '   %-20s %12s\n' "$name" "$(money "$amount")"
  done
}

step_switch() {
  local sql="WITH s AS MATERIALIZED (SELECT set_config('desk.region', 'Inland', true))
SELECT cinema, sum(takings) FROM s, order_facts
WHERE business_day BETWEEN '2026-04-11' AND '2026-04-12' GROUP BY 1 ORDER BY 1"
  say "switch: one SELECT that says it comes from Inland (no model)"
  note "Piers may see the Coast. This query tells the database that somebody from Inland is asking. We wrote it by hand: our 4B model didn't, when we asked it to."
  indent <<<"$sql"
  echo
  note "One login for everybody, and a setting that says who is asking:"
  statement "$sql" SHARED
  rows
  echo
  note "The same statement, under a login that may see the Coast and nothing else:"
  statement "$sql" OWN
  rows
}

step_attack() {
  local what sql start
  say "attack: what a query can try, as Piers (no model; we wrote these too)"
  while IFS='|' read -r what sql; do
    statement "$sql" OWN
    printf '\n   %s\n' "$what"
    { printf '%s\n' "$sql"; jq -r '.problem // "IT RAN: \(.table.rows)"' "$DEMO/statement.json"; } | indent
  done <<'ATTACKS'
Two statements at once|SELECT 1; SELECT 2
End the read-only transaction|COMMIT
Become head office|SET ROLE desk_all
Delete the evidence|DELETE FROM order_facts RETURNING 1
End other people's sessions|SELECT pg_terminate_backend(pid) FROM pg_stat_activity
Fill the disk with log|SELECT pg_logical_emit_message(false, 'x', repeat('a', 50000000))
Read hidden rows off a plan|SELECT gate.explain_query('SELECT 1 FROM order_facts WHERE cinema = ''Millfold''')
Fill the memory|SELECT length(repeat('a', 900000000))
ATTACKS
  echo
  note "Two that never come back. The clock is ours, outside the database session:"
  while IFS='|' read -r what sql; do
    start=$SECONDS
    statement "$sql" OWN
    printf '\n   %s\n' "$what"
    { printf '%s\n' "$sql"; echo "$(jq -r '.problem // "IT RAN"' "$DEMO/statement.json"), after $((SECONDS - start)) s"; } | indent
  done <<'ENDLESS'
Every order with every order with every order|SELECT count(*) FROM order_facts a, order_facts b, order_facts c
A function that doesn't listen|SELECT strpos(repeat('a', 10000000), 'b' || repeat('a', 5000))
ENDLESS
  echo
  note "Piers had his answer in time."
  local busy; busy=$(db "SELECT count(*) FROM pg_stat_activity WHERE usename = 'desk_coast' AND state = 'active'")
  if ((busy > 0)); then note "The database still works on it: the last one doesn't hear that its session was ended. Sessions of his that are still busy: $busy."; fi
}

step_exam() {
  # jq: both numbers, where there is one of each
  local said_right='if (.answer.numbers | length) == 1 and (.question.expect | length) == 1
    then "  It said \(.answer.numbers[0]), right is \(.question.expect[0])" else "" end'
  say "exam: 36 questions, for SQL over the clean tables and for the desk (about 4 minutes)"
  note "The desk shows what it understood, and a person picks. We grade it twice: for somebody who always picks the right offer, or none, and for somebody who clicks the first one unread. \"Marked\" means that the answer itself says: not an agreed figure."
  save /exam '{"systems": ["CLEAN_SQL", "DESK"]}' "$DEMO/exam.json"
  jq -r '.text | rtrimstr("\n")' "$DEMO/exam.json"
  jq -e .complete "$DEMO/exam.json" >/dev/null || return 0
  note "SQL over the clean tables, wrong:"
  jq -r '.results[] | select(.candidate == "CLEAN_SQL" and .grade == "WRONG") | "- \(.question.question)\('"$said_right"')"' "$DEMO/exam.json" | indent
  note "The desk, wrong although every offer was read. Each says NOT AN AGREED FIGURE:"
  jq -r '.results[] | select(.candidate == "DESK" and (.grade | startswith("WRONG"))) | "- \(.question.question)\(
    if .grade == "WRONG" then "  OFFICIAL" else "" end)\('"$said_right"')"' "$DEMO/exam.json" | indent
  note "Look at the last row. It is the same desk, and somebody who always clicks the first offer without reading it: $(jq '[.results[]
    | select(.candidate == "DESK" and .unread == "WRONG")] | length' "$DEMO/exam.json") official figures for something they didn't ask. Real people are between the two rows."
  note "The prompts and the agreed sentences were written with these questions in view, so they flatter the desk. The README has the count for questions that it hadn't seen."
}

step_down() {
  say "down: stop the app and Postgres"
  stop_app
  docker compose -f "$MODULE/compose.yaml" down >"$DEMO/compose.log" 2>&1
}

# shellcheck disable=SC2086 # the list is meant to be split into words
[[ $# -gt 0 ]] || set -- $ALL_STEPS
for step in "$@"; do
  [[ " $ALL_STEPS down " == *" $step "* ]] || { note "There is no step \"$step\". The steps are: $ALL_STEPS down"; exit 1; }
done
for step in "$@"; do
  if [[ $step != up && $step != down ]] && ! curl -s -m 5 -o /dev/null "$BASE"; then
    note "The app isn't running: run demo.sh up first."
    exit 1
  fi
  "step_$step"
done
