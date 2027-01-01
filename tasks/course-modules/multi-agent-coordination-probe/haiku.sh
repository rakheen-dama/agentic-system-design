#!/bin/bash
# The probe on Claude Haiku 5.5: ANTHROPIC_API_KEY=... ./haiku.sh   The key goes to this command only and is never printed. It takes no arguments.
# Stops before a call that could take this round over $0.07 (raw/haiku-3/haiku-spent.txt). Every reply is saved by its request (haiku-replies.jsonl there): a second start asks only what is missing.
# The rounds before ($0.103431 and $0.058338) are in raw/haiku-*.jsonl and raw/haiku-2/; what they asked is in the history of this file.
cd "$(dirname "$0")" && [ -n "$ANTHROPIC_API_KEY" ] || { echo "needs ANTHROPIC_API_KEY"; exit 1; }
unset ANT_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000 HAIKU_LIMIT=0.07 HAIKU_OUT="${HAIKU_OUT:-$PWD/raw/haiku-3}"; mkdir -p "$HAIKU_OUT"
/opt/homebrew/bin/python3 -B run.py fresh.json "$HAIKU_OUT/fresh.jsonl" team relay; END=$?
echo "spent: \$$(cat "$HAIKU_OUT/haiku-spent.txt")"
env -u ANTHROPIC_API_KEY /opt/homebrew/bin/python3 -B tab.py "$HAIKU_OUT/fresh.jsonl"
exit $END
