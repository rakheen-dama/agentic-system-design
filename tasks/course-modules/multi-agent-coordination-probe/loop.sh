#!/bin/bash
# loop.sh cases.json out.jsonl version... : one lock of about two minutes after the other, until every case is answered
cd "$(dirname "$0")" || exit 1
MAIN="$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"
while :; do
  env -u ANTHROPIC_API_KEY -u ANT_API_KEY "$MAIN/.claude/tools/machine-lock.py" probe -- ${RUN:-/opt/homebrew/bin/python3 -B ${SCRIPT:-run.py}} "$@"
  [ $? -eq 3 ] || break
done
