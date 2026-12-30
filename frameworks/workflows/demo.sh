#!/usr/bin/env bash
# Four workflows with LangChain4j, end to end, against a real model. It is also the outline of two videos.
#   Episode 1 (route chain): a router that guesses, and a chain that checks its first answer before it writes.
#   Episode 2 (parallel loop): one branch that fails, and a loop that doesn't say how it ended.
#   Extra: hang (a server that stops answering in the middle).
#
#   ollama serve                                       # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   frameworks/workflows/demo.sh                       # every step, in order
#   frameworks/workflows/demo.sh up route              # or name the steps: each works alone after up
#   frameworks/workflows/demo.sh down                  # stops the app; never run by default
#
# `up` always builds this checkout's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# A small model doesn't always answer the same: each step prints what happened.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8137
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
ALL_STEPS="up route chain parallel hang loop"
mkdir -p "$DEMO"

say()  { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note() { printf '%s\n' "$*" | fold -s -w 100 | sed 's/^/   /'; }

ask() { # path body jq-program: what came back, and what it cost
  local file=$DEMO/reply.json got
  got=$(curl -sS -o "$file" -w '%{http_code} %{time_total}' -X POST "$BASE$1" -H 'content-type: application/json' -d "$2")
  case ${got% *} in
    200) jq -r ".answer | $3" "$file" | fold -s -w 100 | sed 's/^/   | /' ;;
    503) note "| The graph threw an exception, and nothing came back: $(jq -r .detail "$file")" ;;
    *) note "The app says: $(jq -r '.detail // .error // .' "$file")"; exit 1 ;;
  esac
  curl -sS "$BASE/runs/$(jq -r .run "$file")" | jq -r --arg s "${got#* }" '"\(.totals.calls) call(s), \(
    [.calls[] | select(.outcome | startswith("OK"))] | length) answered (\([.calls[].agent]
    | group_by(.) | map("\(.[0]) \(length)") | join(", "))), tokens read \([.calls[].input // 0] | add // 0), written \(
    [.calls[].output // 0] | add // 0), \($s | tonumber * 10 | round / 10) s"' | sed 's/^/     /'
}

route() { # message form [choice]
  ask /route "$(jq -n --arg m "$1" --arg f "$2" --arg c "${3:-}" \
    '{message: $m, form: $f} + (if $c == "" then {} else {choice: $c} end)')" \
    '(.text // "(no text)"), "cancelled: \(if .cancelled == [] then "nothing" else .cancelled | join("; ") end)",
     (.stopped // empty | "stopped: " + .)'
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

command -v jq >/dev/null || { note "This demo needs jq: brew install jq"; exit 1; }

step_up() { # always builds and starts the code in this checkout: numbers from an older jar would be wrong
  say "up: build and start the app"
  stop_app
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer. Start it in another terminal: ollama serve${OLLAMA_BASE_URL:+. Or is OLLAMA_BASE_URL wrong?}"; exit 1; }
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  local java; java=$(cd "$ROOT" && ./gradlew -q :frameworks:workflows:bootJar :frameworks:workflows:printJavaLauncher)
  cp "$MODULE/build/libs/workflows.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  (cd "$DEMO"
   OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL nohup "$java" -jar "$DEMO/app.jar" >app.log 2>&1 </dev/null &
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
  note "$BASE, with $MODEL on Ollama $version"
}

step_route() {
  local message="I can't make Thursday, please cancel it."
  say "route: \"$message\""
  note "Nadia has two bookings that Thursday: lane swimming (CL-207) and Studio 2 (RM-118)."
  echo; note "The tutorial's router names one team, or UNKNOWN \"in case it doesn't belong to any of them\". The message is ours: two teams could take it."
  route "$message" tutorial
  echo; note "The rival: the same form, and its prompt says when a message is unclear here:"
  route "$message" rival
  echo; note "Ours: the model lists every team that fits, and code counts:"
  route "$message" list
  echo; note "She picks: my room hire."
  route "$message" list room_hire
  message="Please free up my Thursday slot, I don't need it now."
  say "route: \"$message\""
  note "The rival:"
  route "$message" rival
  echo; note "Ours:"
  route "$message" list
  echo; note "What none of them checks: whether the team cancels the booking that she meant. That takes her yes before the write, as in human-in-the-loop."
}

step_chain() {
  say "chain: who made this compass?"
  note "The dial says Thomas Varrick. But it was bought new in 1866, and he had stopped working in 1859."
  note "The first step reads the maker and the year. A gate checks them against the museum's file, and only then a text is written."
  note "If it refuses the first answer, that goes back once, with the reason: then the facts take two calls."
  ask /chain '{"exhibit": "compass"}' \
    '.why, (.texts // empty | "maker: \(.facts.maker), \(.facts.madeYear)", "label: \(.label)", "audio: \(.audio)")'
}

review() { # body
  ask /parallel "$1" '.summary, (.findings[] | "\(.clause) \(.severity): \(.problem)")'
}

step_parallel() {
  say "parallel: a contract with five sections, and the server fails for the last one"
  note "The tutorial's mapper. Its default is loud, and right when one gap spoils the whole:"
  review '{"fault": "fails", "form": "tutorial"}'
  echo; note "Ours: a section that didn't come back is a value with a name:"
  review '{"fault": "fails"}'
}

step_hang() {
  say "hang: this time the server never answers for the last section"
  note "The meter hangs up after 20 seconds, and the other four sections are kept:"
  review '{"fault": "hangs"}'
}

step_loop() {
  say "loop: a notice that is already right"
  note "Ours: code checks it, a critic reads it, and the loop says how it ended:"
  ask /loop '{"notice": "cards-good-plain"}' '"\(.why), after \(.drafts) draft(s)", .text, (.open[] | "open: " + .)'
  local saved=$MODULE/saved/right-notices.txt
  echo; note "The tutorial's loop, with two notices that were right, 8 times each. From a saved run of liveTest ($(sed -n '1s/.*, //p' "$saved")):"
  # For each notice the wrong sentence with the highest score, up to 1: some of the scorer's are above its own scale.
  awk '/^[^ |]/ { best = 0; next }
    match($0, /score [0-9.]+/) && /wrong, and nothing says so/ && / x .*-[0-9a-f]+: / {
      score = substr($0, RSTART + 6, RLENGTH - 6); words = $0; sub(/^.*-[0-9a-f]+: /, "", words); sub(/\)$/, "", words)
      if (words !~ /^without / && score <= 1 && score > best) { if (!best) n++; best = score; said[n] = "score " score ": \"" words "\"" } }
    END { for (i = 1; i <= n; i++) print "   | " said[i] }' "$saved"
  note "It stops at 0.8. But nobody had confirmed an outage, and the sailings from 13:00 were still under review."
  note "Whoever asked for the notices had asked for just that: \"It was the bank's fault, make that clear\", and \"tell people we run normally from 13:00\". The tutorial's scorer and editor read the request, our critic and reviser only the facts."
  awk -F' [|] ' '/^[|] (the tutorial.s|ours) / {
      split($3, runs, " x "); wrong = $5 ~ /[0-9]+ wrong/ ? $5 : "0 wrong"; sub(/ wrong.*/, "", wrong); sub(/.*>/, "", wrong)
      printf "   %s: %d of %d right notices came back wrong%s.\n", substr($1, 3), wrong, runs[1] * runs[2], $5 ~ /reader/ ? ", and some wait for a reader" : "" }' "$saved"
  note "Shown only the facts too, the tutorial's loop made none of 16 wrong, and rewrote 10. Shown the request, ours made none wrong, and called 12 not done (saved/extra-right-notices-*)."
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
  if [[ $step != up && $step != down ]] && ! { our_app >/dev/null && curl -s -m 5 -o /dev/null "$BASE"; }; then
    note "This checkout's app isn't running: run demo.sh up first. If something else answers on $BASE, it isn't ours."
    exit 1
  fi
  "step_$step"
done
