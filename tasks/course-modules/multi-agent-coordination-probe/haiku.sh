#!/bin/bash
# The probe on Claude Haiku 5.5: ANTHROPIC_API_KEY=... ./haiku.sh   The key goes to this command only and is never printed.
# Stops before a call that could take this round over $0.08 (raw/haiku-2/haiku-spent.txt). Every reply is saved by its request (haiku-replies.jsonl there): a second start asks only what is missing.
# UNTIL=form asks only for the two letters that want music not to dance to, and stops. The round before ($0.103431) is in raw/haiku-*.jsonl.
cd "$(dirname "$0")" && [ -n "$ANTHROPIC_API_KEY" ] || { echo "needs ANTHROPIC_API_KEY"; exit 1; }
unset ANT_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000 HAIKU_LIMIT=0.08 HAIKU_OUT="${HAIKU_OUT:-$PWD/raw/haiku-2}"; OUT="$HAIKU_OUT"; mkdir -p "$OUT"
p() { /opt/homebrew/bin/python3 -B "$@" || { echo "spent: \$$(cat "$OUT/haiku-spent.txt")"; exit 1; }; }
t() { env -u ANTHROPIC_API_KEY /opt/homebrew/bin/python3 -B tab.py "$@"; }
ONLY=E8,E11 p run.py fresh.json "$OUT/fresh.jsonl" reader team
if [ "$UNTIL" != form ]; then
  p run.py fresh.json "$OUT/fresh.jsonl" reader team relay
  p again.py "$OUT/again.jsonl"
  p run.py film.json "$OUT/film.jsonl" team relay reader
fi
echo "spent: \$$(cat "$OUT/haiku-spent.txt")"
for f in fresh film; do [ -f "$OUT/$f.jsonl" ] && t "$OUT/$f.jsonl"; done
