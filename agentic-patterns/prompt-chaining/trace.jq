# One line per model call of a run (GET /runs/{id}). Used by demo.sh.
.trace[] | .data | if .outcome == "OK"
  then "\(.purpose) call: \(.inputTokens) tokens in (\(.cachedInputTokens) cached), \(.outputTokens) out, \(.latencyMs) ms"
  else "\(.purpose) call: \(.outcome) \(.limit // .error)" end
