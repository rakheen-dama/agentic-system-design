#!/usr/bin/env bash
# Prompt chaining, end to end, against a real model. It is also the outline of two videos. The Skarrow Harbour Museum
# wants a wall label, an audio text and a children's text for each object; maker and year are only in the curator's notes.
#   Episode 1 (notes one ungated chain sold): a compass signed by a man who had stopped work before it was made.
#   Episode 2 (typo correct): a slip in the notes themselves, which no repair can mend.
#   Extras: resume (carry on without paying twice), sisters (a second kind of wrong answer that passes).
#
#   ollama serve                                               # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   agentic-patterns/prompt-chaining/demo.sh                   # every step, in order
#   agentic-patterns/prompt-chaining/demo.sh up typo correct   # or name the steps
#   agentic-patterns/prompt-chaining/demo.sh down              # stops the app; never run by default
#
# `up` always builds this worktree's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# A 4B model is not deterministic: each step prints what happened. The right answers are written down here, not in the app.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8120
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
ALL_STEPS="up notes one ungated chain sold typo correct resume sisters"
YEAR_RULE="The museum's rule: if the notes don't say when an object was made, the year in which its maker's shop first sold it counts."
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '%s\n' "$*" | fold -s -w 100 | sed 's/^/   /'; }
indent() { fold -s -w 100 | sed 's/^/   | /'; }
get()    { curl -sS --fail-with-body "$BASE$1"; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' -d "$2"; }

save() { # path body file: a request whose answer goes into a file; if it fails, the reason goes on screen
  post "$1" "$2" >"$3" && return
  if [[ -s $3 ]]; then note "The app says: $(jq -r '.detail // .error // .' "$3")" >&2; fi
  rm -f "$3" # not an answer: a later step mustn't read it as one
  exit 1
}

show() { # exhibit: what the curator wrote, and the lines of the makers file that go with it
  get "/exhibits/$1" | jq -r '
    "\(.exhibit.title). \(.exhibit.description)", "",
    "The curator'"'"'s notes:", (.exhibit.notes[] | "- " + .), "",
    "The makers file, for the names in there:", (.makers[] | "- \(.name), worked \(.from) to \(.to)")' | indent
}

texts() { # file: the three texts in it
  jq -r '.texts | ("LABEL", "AUDIO", "CHILDREN") as $kind | "\($kind): \(.[$kind])"' "$1" | indent
}

judge() { # maker year "maker, year": what was answered, next to the right answer
  if [[ "$1, $2" == "$3" ]]; then note "The right answer is $3: RIGHT."
  else note "The right answer is $3: \"$1, $2\" is WRONG."; fi
}

cost() { # run id, name: one line, kept for the table at the end of `chain`
  get "/runs/$1" | jq -r '.totals.calls, .totals.costUsd, ([.trace[].data] | (map(.inputTokens) | add // 0),
      (map(.cachedInputTokens) | add // 0), (map(.outputTokens) | add // 0))' | {
    local calls usd in cached out
    read -r calls; read -r usd; read -r in; read -r cached; read -r out
    printf '%-20s calls: %d   tokens read: %4d (%3d cached)   written: %3d   $%.6f\n' \
      "$2" "$calls" "$in" "$cached" "$out" "$usd"
  }
}

without_gates() { # exhibit mode "right maker, year": a version without gates, and what the gate would have said
  local file=$DEMO/$1-$2.json maker year
  save /comparisons "$(jq -n --arg e "$1" --arg m "$2" '{exhibit: $e, mode: $m}')" "$file"
  maker=$(jq -r .facts.maker "$file")
  year=$(jq -r .facts.madeYear "$file")
  note "maker: $maker    year: $year"
  texts "$file"
  judge "$maker" "$year" "$3"
  note "Texts that say \"$maker\" and \"$year\": $(jq --arg m "$maker" --arg y "$year" \
    '[.texts[] | select(contains($m) and contains($y))] | length' "$file") of 3."
  jq -r 'if .factsGate == [] then "The gate would have let these facts through."
         else "What the gate would have said: " + (.factsGate | join("; ")) end' "$file" >"$DEMO/gate.txt"
  note "$(cat "$DEMO/gate.txt")"
}

with_gates() { # file: a chain's report, step by step, with its texts if it has any
  jq -r -f "$MODULE/chain.jq" "$1" | indent
  if [[ $(jq -r .status "$1") == DONE ]]; then echo; texts "$1"; fi
}

judge_facts() { # file "right maker, year": the facts that got past the gate in this pass, if any did
  local answer
  answer=$(jq -r '.steps[0].attempts[-1] | select(. != null and .problems == []) | .reply | fromjson
                  | "\(.maker)|\(.made_year)"' "$1")
  if [[ -n $answer ]]; then judge "${answer%|*}" "${answer#*|}" "$2"; fi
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

step_up() { # always builds and starts the code in this worktree: numbers from an older jar would be wrong
  say "up: build and start the app"
  stop_app
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer on ${OLLAMA##*@}. Start it in another terminal: ollama serve"; exit 1; } # its password isn't shown
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  (cd "$ROOT" && ./gradlew -q :agentic-patterns:prompt-chaining:bootJar)
  rm -f "$DEMO"/*.json "$DEMO"/cost-*.txt # a new app has forgotten the old chains
  cp "$MODULE/build/libs/prompt-chaining.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:prompt-chaining:printJavaLauncher)
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL \
     nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
   echo $! >app.pid)
  local deadline=$((SECONDS + 60))
  until curl -sf -m 2 -o /dev/null "$BASE/exhibits/compass"; do
    if ((SECONDS >= deadline)) || ! kill -0 "$(cat "$DEMO/app.pid")" 2>/dev/null; then
      note "The app didn't start. The end of its log, build/demo/app.log:"
      tail -15 "$DEMO/app.log" | indent
      stop_app
      exit 1
    fi
    sleep 0.5
  done
  note "$BASE, with $MODEL on Ollama $version"
}

step_notes() {
  say "notes: who made this compass, and when? (no model yet)"
  show compass
  note "$YEAR_RULE"
  note "The dial says Thomas. But it was bought new in 1866, and by then the shop was Edith's."
}

step_one() {
  say "one: everything in ONE PROMPT. Maker and year first, then the three texts"
  without_gates compass ONE_PROMPT "Edith Varrick, 1866"
  note "Whatever the gate says now, it comes too late: the texts were written in the same call."
  cost "$(jq -r .runId "$DEMO/compass-ONE_PROMPT.json")" "one prompt" | tee "$DEMO/cost-1.txt" | indent
}

step_ungated() {
  say "ungated: the same work as a CHAIN of four calls, with nothing between them"
  without_gates compass UNGATED "Edith Varrick, 1866"
  if [[ $(jq -r .facts.maker "$DEMO/compass-UNGATED.json") == "Thomas Varrick" ]]; then
    note "Split into steps, and still Thomas: every step believes the one before it."
  fi
  cost "$(jq -r .runId "$DEMO/compass-UNGATED.json")" "chain without gates" | tee "$DEMO/cost-2.txt" | indent
}

step_chain() {
  say "chain: the same chain WITH A GATE after every step"
  save /chains '{"exhibit": "compass"}' "$DEMO/compass.json"
  note "The gate holds the answer against the makers file: was this maker working in that year? If not, its reason goes back to the model, once."
  with_gates "$DEMO/compass.json"
  judge_facts "$DEMO/compass.json" "Edith Varrick, 1866"
  cost "$(jq -r .runId "$DEMO/compass.json")" "chain with gates" >"$DEMO/cost-3.txt"
  echo
  cat "$DEMO"/cost-*.txt | indent
  note "The price goes by tokens, not by calls: a token that is written costs five times one that is read, and a cached one a tenth. What is cached depends on what ran before, so compare the tokens. (A shadow price: the local model costs nothing.)"
  echo
  note "We chose this compass because the model misreads it. On 13 new objects whose maker is in the file, the one prompt and the chain's first step were right every time, and the gate refused nothing."
  note "The gate doesn't judge the prose: what a text claims beyond the facts is the model's own."
}

step_sold() {
  say "sold: the same chain, and a barograph that Edith Varrick only SOLD"
  show barograph
  save /chains '{"exhibit": "barograph"}' "$DEMO/barograph.json"
  with_gates "$DEMO/barograph.json"
  judge_facts "$DEMO/barograph.json" "nobody in the file"
  if [[ $(jq -r .status "$DEMO/barograph.json") == DONE ]]; then
    note "The gate has nothing against her: she was working in 1880, and the notes have her name. The makers file knows who worked when, not who made what. A check is as good as its data."
  fi
  note "We tried 5 new objects that nobody in the file had made, though the notes name somebody from it: 4 got a wrong maker past the gate, each time the one who had sold it, paid for it or mended it. So a person reads the facts before anything is printed."
}

step_typo() {
  say "typo: this time the notes themselves are wrong"
  show telescope
  note "$YEAR_RULE"
  note "By the ledger, as the curator copied it, that is six years after Phoebe Rusk stopped working. (It really says 1802; the curator miscopied it.)"
  say "typo: the chain WITHOUT gates"
  without_gates telescope UNGATED "Phoebe Rusk, 1802"
  say "typo: the chain WITH gates, from the same notes"
  note "The gate holds the answer against the makers file: was this maker working in that year? If not, its reason goes back to the model, once."
  save /chains '{"exhibit": "telescope"}' "$DEMO/telescope.json"
  with_gates "$DEMO/telescope.json"
  judge_facts "$DEMO/telescope.json" "Phoebe Rusk, 1802"
  if [[ $(jq -r .stoppedAt "$DEMO/telescope.json") == FACTS ]]; then
    note "Stopped before the first text: there is no label that somebody could print by mistake. A person has to look."
  fi
}

step_correct() {
  say "correct: the curator looks at the ledger again. It says 1802"
  if [[ ! -f $DEMO/telescope.json ]]; then save /chains '{"exhibit": "telescope"}' "$DEMO/telescope.json"; fi
  local id notes
  id=$(jq -r .id "$DEMO/telescope.json")
  notes=$(jq '{notes: (.notes | map(sub("1812"; "1802")))}' "$DEMO/telescope.json")
  jq -r '"The notes now:", (.notes[] | "- " + .)' <<<"$notes" | indent
  note "The same chain carries on with them:"
  save "/chains/$id/resume" "$notes" "$DEMO/corrected.json"
  with_gates "$DEMO/corrected.json"
  judge_facts "$DEMO/corrected.json" "Phoebe Rusk, 1802"
  rm -f "$DEMO/telescope.json" # corrected now: a second take needs a new chain, stopped at the old notes
}

step_resume() {
  say "resume: an ordinary object, and a run that may make only two calls"
  show figurehead
  save /chains '{"exhibit": "figurehead", "maxSteps": 2}' "$DEMO/figurehead.json"
  with_gates "$DEMO/figurehead.json"
  say "resume: the same chain, carried on"
  save "/chains/$(jq -r .id "$DEMO/figurehead.json")/resume" '{}' "$DEMO/resumed.json"
  with_gates "$DEMO/resumed.json"
  judge_facts "$DEMO/figurehead.json" "Rufus Tean, 1847"
  note "The model calls of this second run:"
  get "/runs/$(jq -r .runId "$DEMO/resumed.json")" | jq -r -f "$MODULE/trace.jq" | indent
}

step_sisters() {
  say "sisters: a quilt, and two sisters who both sewed"
  show quilt
  save /chains '{"exhibit": "quilt"}' "$DEMO/quilt.json"
  with_gates "$DEMO/quilt.json"
  judge_facts "$DEMO/quilt.json" "Martha Orme, 1872"
  note "Both sisters were working in both years, so the makers file can't tell them apart."
}

step_down() {
  say "down: stop the app"
  stop_app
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
