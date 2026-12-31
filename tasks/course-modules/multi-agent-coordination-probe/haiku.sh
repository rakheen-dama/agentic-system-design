#!/bin/bash
# The probe on Claude Haiku 5.5: ANTHROPIC_API_KEY=... ./haiku.sh   The key goes to this command only and is never printed.
# Stops before a call that could take the sum over $0.15 (raw/haiku-spent.txt). Every reply is saved by its request (raw/haiku-replies.jsonl): a second start asks only what is missing.
cd "$(dirname "$0")" && [ -n "$ANTHROPIC_API_KEY" ] || { echo "needs ANTHROPIC_API_KEY"; exit 1; }
unset ANT_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000; OUT="${HAIKU_OUT:-raw}"
p() { /opt/homebrew/bin/python3 -B "$@" || { echo "spent: \$$(cat "$OUT/haiku-spent.txt")"; exit 1; }; }
p run.py film.json "$OUT/haiku-film.jsonl" plain sheet reader
p run.py fresh.json "$OUT/haiku-fresh.jsonl" reader plain sheet relay
p change.py "$OUT/haiku-change.jsonl"
p run.py fresh.json "$OUT/haiku-fresh.jsonl" single
echo "spent: \$$(cat "$OUT/haiku-spent.txt")"
env -u ANTHROPIC_API_KEY /opt/homebrew/bin/python3 -B tab.py "$OUT/haiku-film.jsonl"; env -u ANTHROPIC_API_KEY /opt/homebrew/bin/python3 -B tab.py "$OUT/haiku-fresh.jsonl"
