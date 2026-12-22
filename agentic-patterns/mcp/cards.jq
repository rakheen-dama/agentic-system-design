# The first lines of a tool card (GET /tools) as a person reads it; demo.sh prints the definition below them in full.
# Run with `jq -a`, which writes every character outside ASCII as an escape: a hidden or lookalike letter can then be seen.
"\(.status)  \(.name)   \(.fingerprint[:12])...",
"     runs: \(.identity)",
(if .definition.annotations.readOnlyHint then "     the server says that it only reads (no code here believes it)" else empty end),
(if .changed != [] then "     changed since it was approved: \(.changed | join(", "))" else empty end)
