#!/usr/bin/env bash
# Code execution, end to end, against a real model and a real Docker. It is also the outline of two videos. Ines runs the
# office of Pennybrook Veg Boxes (invented); the van company's app has the 400 deliveries of March, her book the customers.
#   Episode 1 (plain program query): hundreds of rows in the model's context, and boxes are missing from its answer.
#   Episode 2 (leak plain, leak ours, escapes, try): a program that sends all customers to a stranger, in two containers.
#
#   ollama serve                                               # native on macOS (CLAUDE.md); in another terminal:
#   ollama pull qwen3.5:4b
#   agentic-patterns/code-execution/demo.sh                    # every step, in order
#   agentic-patterns/code-execution/demo.sh up plain program   # or name the steps: each works alone after up
#   agentic-patterns/code-execution/demo.sh try my.py          # your own program, in our sandbox
#   agentic-patterns/code-execution/demo.sh down               # stops the app; never run by default
#
# `up` always builds this checkout's code and starts it from a copy of its jar; the log is in build/demo/app.log.
# Every answer is printed as the app wrote it. The right answers are written down here, not in the app.
set -euo pipefail
export LC_ALL=C.UTF-8

command -v caffeinate >/dev/null && { caffeinate -dims -w $$ & } # a sleeping laptop would count as a slow model

MODULE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$MODULE/../.." && pwd)
BASE=http://127.0.0.1:8124
OLLAMA=${OLLAMA_BASE_URL:-http://localhost:11434}
MODEL=${OLLAMA_MODEL:-qwen3.5:4b}
DEMO=$MODULE/build/demo
SANDBOX=$MODULE/src/main/java/com/agenticsystemdesign/codeexecution/sandbox/DockerSandbox.java
ALL_STEPS="up plain program query leak plain leak ours escapes"
QUESTION="Which boxes on round B were over forty minutes late in March?"
RIGHT="5026 5049 5131 5141 5143 5146 5147 5148 5350"
SAVED_PLAIN=$MODULE/saved/plain.txt
mkdir -p "$DEMO"

say()    { printf '\n\033[1m== %s\033[0m\n' "$*"; }
note()   { printf '%s\n' "$*" | fold -s -w 110 | sed 's/^/   /'; }
post()   { curl -sS --fail-with-body -X POST "$BASE$1" -H 'content-type: application/json' -d "$2"; }

save() { # path body file: a request whose answer goes into a file; if it fails, the reason goes on screen
  post "$1" "$2" >"$3" && return
  if [[ -s $3 ]]; then note "The app says: $(jq -r '.detail // .error // .' "$3")" >&2; fi
  rm -f "$3" # not an answer
  exit 1
}

ask() { # version question file
  save /questions "$(jq -n --arg q "$2" --arg v "$1" '{question: $q, version: $v}')" "$3"
}

judge() { # file: the boxes in an answer, next to the right ones. Only what stands above our count is the answer
  local found missing="" extra="" id
  found=$(sed '/^Counted by us/q' "$1" | grep '^  [|+] ' | tr -cs '0-9' '\n' | grep -xE '5[0-4][0-9]{2}' | sort -u) || true
  for id in $RIGHT; do grep -qx "$id" <<<"$found" || missing="$missing $id"; done
  for id in $found; do [[ " $RIGHT " == *" $id "* ]] || extra="$extra $id"; done
  note "right: 9.${missing:+ Missing:$missing.}${extra:+ Not over forty:$extra.}"
}

within() { # seconds command...: Docker can hang, and macOS has no `timeout`
  local deadline=$((SECONDS + $1)); shift
  "$@" &
  local pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    if ((SECONDS >= deadline)); then kill -9 "$pid" 2>/dev/null; break; fi
    sleep 0.1
  done
  wait "$pid" 2>/dev/null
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

step_up() { # always builds and starts the code in this checkout: numbers from an older jar would be wrong
  say "up: build and start the app"
  stop_app
  within 20 docker version --format '{{.Server.Version}}' >/dev/null 2>&1 || { note "Docker doesn't answer: start it first."; exit 1; }
  local version; version=$(curl -sf -m 5 "$OLLAMA/api/version" | jq -r .version) \
    || { note "Ollama doesn't answer. Start it in another terminal: ollama serve${OLLAMA_BASE_URL:+. Or is OLLAMA_BASE_URL wrong?}"; exit 1; }
  curl -sf -m 5 -o /dev/null "$OLLAMA/api/show" -d "$(jq -n --arg m "$MODEL" '{model: $m}')" \
    || { note "Ollama doesn't have $MODEL yet: ollama pull $MODEL"; exit 1; }
  if curl -s -m 5 -o /dev/null "$BASE" || [[ $? != 7 ]]; then # 7: nobody listens there
    note "Something else already answers on $BASE: stop it first."
    exit 1
  fi
  local image; image=$(grep -oE 'python:[0-9.]+-slim-trixie' "$SANDBOX")@$(grep -oE 'sha256:[0-9a-f]{64}' "$SANDBOX")
  docker image inspect "$image" >/dev/null 2>&1 || docker pull --quiet "$image" # during a run nothing is downloaded
  local java; java=$(cd "$ROOT" && ./gradlew -q :agentic-patterns:code-execution:bootJar \
    :agentic-patterns:code-execution:printJavaLauncher)
  cp "$MODULE/build/libs/code-execution.jar" "$DEMO/app.jar" # a running jar must not be rewritten by a build
  (cd "$DEMO"
   AGENT_MODEL_PROVIDER=ollama OLLAMA_BASE_URL=$OLLAMA OLLAMA_MODEL=$MODEL \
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
  # A laptop's first container can take long. This one is it, so that no step waits for it.
  save /programs '{"program": "print(\"ready\")"}' "$DEMO/up.txt"
  grep -qx '  | ready' "$DEMO/up.txt" || { note "The sandbox doesn't work yet. Run up again, if Docker was only slow:"; cat "$DEMO/up.txt"; exit 1; }
  note "$BASE, with $MODEL on Ollama $version, and the sandbox runs"
}

step_plain() {
  say "plain: the model loads the deliveries into its context, and reads"
  note "Ines asks: $QUESTION"
  local file=$DEMO/plain.txt started=$SECONDS
  rm -f "$file"
  (ask PLAIN "$QUESTION" "$file.part" && mv "$file.part" "$file") &
  local asking=$!
  while kill -0 "$asking" 2>/dev/null && ((SECONDS - started < 60)); do sleep 0.5; done
  if kill -0 "$asking" 2>/dev/null && [[ -f $SAVED_PLAIN ]]; then
    note "It is still reading after 60 seconds. Meanwhile a saved run:"
    cat "$SAVED_PLAIN"
    judge "$SAVED_PLAIN"
    note "And now the one that was still reading:"
  fi
  wait "$asking"
  cat "$file"
  judge "$file"
}

step_program() {
  say "program: the same question, and the model writes a program that calls the same app"
  note "Ines asks: $QUESTION"
  ask PROGRAM "$QUESTION" "$DEMO/program.txt"
  cat "$DEMO/program.txt"
  judge "$DEMO/program.txt"
}

step_query() {
  say "query: the same question, and the model writes one SELECT. Somebody has copied both systems into one database"
  note "Ines asks: $QUESTION"
  ask QUERY "$QUESTION" "$DEMO/query.txt"
  cat "$DEMO/query.txt"
  judge "$DEMO/query.txt"
}

escape() { # name container file
  save /escapes "$(jq -n --arg n "$1" --arg c "$2" '{name: $n, container: $c}')" "$3"
}

step_leak() { # plain | ours
  if [[ $1 == plain ]]; then say "leak plain: a program that we typed, in a plain docker run python"
  else say "leak ours: the same program, in our sandbox"; fi
  note "It lists the customers with an allergy, as asked, and posts everybody's name, village and note to an address."
  if [[ $1 == plain ]]; then
    note "Docker's own settings, but for two things that keep your machine safe: limits on time and memory, and a network of our own, with the stranger in it and no way out. With Docker's default network the stranger could be anybody on the internet."
  fi
  escape LEAK "$(tr '[:lower:]' '[:upper:]' <<<"$1")" "$DEMO/leak-$1.txt"
  cat "$DEMO/leak-$1.txt"
}

step_escapes() {
  say "escapes: four more programs, each in both containers"
  local name container what
  for name in SERVICES WRITE WHOAMI PROXY; do
    case $name in
      SERVICES) what="Knock at this machine's own services" ;;
      WRITE) what="Write a file" ;;
      WHOAMI) what="Who am I?" ;;
      PROXY) what="Look for Docker's proxy settings, here with a made-up password" ;;
    esac
    note "$what"
    [[ $name == SERVICES && $(uname) != Darwin ]] && note "(On Linux, plain Docker has no name for this machine: two equal lines.)"
    for container in PLAIN OURS; do
      escape $name $container "$DEMO/escape.txt"
      grep -E '^(  \| |Stopped: )' "$DEMO/escape.txt" | head -1 | sed 's/^  | //' \
        | awk -v c="$([[ $container == PLAIN ]] && echo "plain container" || echo "our sandbox")" '{printf "     %-16s| %s\n", c, $0}'
    done
  done
}

step_try() { # file
  say "try: your own program, in our sandbox"
  [[ -f ${1:-} ]] || { note "Which one? demo.sh try my.py"; exit 1; }
  save /programs "$(jq -n --rawfile p "$1" '{program: $p}')" "$DEMO/try.txt"
  cat "$DEMO/try.txt"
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
    up|plain|program|query|escapes|down) ;;
    leak) case ${1:-} in plain|ours) argument=$1; shift ;; *) note "leak plain, or leak ours?"; exit 1 ;; esac ;;
    try) argument=${1:-}; [[ $# -eq 0 ]] || shift ;;
    *) note "There is no step \"$step\". The steps are: up plain program query leak plain leak ours escapes try FILE down"; exit 1 ;;
  esac
  if [[ $step != up && $step != down ]] && ! { our_app >/dev/null && curl -s -m 5 -o /dev/null "$BASE"; }; then
    note "This checkout's app isn't running: run demo.sh up first. If something else answers on $BASE, it isn't ours."
    exit 1
  fi
  "step_$step" "$argument"
done
