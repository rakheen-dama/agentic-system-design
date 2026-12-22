# One run (GET /runs/{id}) as a person would want to read it. Used by demo.sh.
def version: . as $row | .proposal | "\(.action) v\(.version) \(.params | del(.order_id, .performance_id) | to_entries | map("\(.key)=\(.value)") | join(" "))"
  + "  [\(.verdict.level): \(.verdict.rule)]  made by \(.madeBy.name)"
  + ($row | "  -> \(.outcome // "open")\(if .decidedBy then " by " + .decidedBy else "" end)"
    + (if .decisionReason then " (\(.decisionReason))" else "" end) + (if .result then ": " + .result else "" end));

def calls: [.events[] | select(.kind == "MODEL_CALL") | .data];

"status:  \(.status)",
(.proposals[] | "         " + version),
(.events[] | select(.kind == "TOLD") | .data.results[] | "told:    " + .),
(if .status == "DONE" then "draft:   \(.reply | gsub("\\s+"; " "))" elif .reply then "stopped: \(.reply)" else empty end),
"used:    \(.calls) model calls, \(calls | map(.inputTokens // 0) | add // 0) tokens in, \(calls | map(.outputTokens // 0) | add // 0) out, "
  + "\(calls | map(.modelMs // 0) | add // 0) ms of model time, $\(.costUsd * 1e6 | round / 1e6)"
