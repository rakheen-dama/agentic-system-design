#!/bin/bash
# The probes on Claude Haiku 5.5: ANTHROPIC_API_KEY=... JOB=<file with one probe command a line> HAIKU_LIMIT=0.05 ./haiku.sh   The key goes to this command only and is never printed. It takes no arguments.
# Stops before a call that could take the whole stage over HAIKU_LIMIT (raw/haiku/spent.txt; never more than $0.43). A second start asks only what is missing.
cd "$(dirname "$0")" && [ -n "$ANTHROPIC_API_KEY" ] && [ -f "$JOB" ] || { echo "needs ANTHROPIC_API_KEY and JOB"; exit 1; }
unset ANT_API_KEY; export PROBE_MODEL=haiku SECONDS_MAX=100000; END=0
while read -r LINE; do [ -n "$LINE" ] || continue; echo "== $LINE"; env $LINE </dev/null; END=$?; [ $END -eq 0 ] || break; done < "$JOB"
echo "spent in all: \$$(cat "${HAIKU_OUT:-raw/haiku}/spent.txt")"; exit $END
