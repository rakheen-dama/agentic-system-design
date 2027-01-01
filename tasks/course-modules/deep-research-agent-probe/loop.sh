#!/bin/bash
# loop.sh <command...> : runs a probe in pieces of about two minutes, each under the machine lock, until it has nothing left to ask (exit 3 means: start me again)
cd "$(dirname "$0")" || exit 1
MAIN="$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"
while :; do env -u ANTHROPIC_API_KEY -u ANT_API_KEY "$MAIN/.claude/tools/machine-lock.py" probe -- "$@"; E=$?; [ $E -eq 3 ] || exit $E; done
