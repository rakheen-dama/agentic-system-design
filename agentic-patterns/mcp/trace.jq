# One line per event of a run's trace (GET /runs/{id}), then what the run used. Used by demo.sh.
def call: "\(.purpose) call: \(.inputTokens) in (\(.cachedInputTokens) cached), \(.outputTokens) out, \(.latencyMs) ms";

def line: gsub("</?outside_text[^>]*>"; "") | gsub("^\\s+|\\s+$"; "") | gsub("\n"; "; ");

def event:
  if .kind == "TOOLS" then "OFFERED (\(.data.toolbox)): \(if .data.offered == [] then "nothing" else .data.offered | join(", ") end)"
  elif .kind == "CHECK" then "CHECK \(.data.tool): \(if .data.unchanged then "as approved" else "CHANGED" end), asked and compared in \(.data.ms) ms"
  elif .kind == "TOOL" then "TOOL \(.data.name) \(.data.arguments | tojson): \(if .data.ok then "" else "NO RESULT. " end)\(.data.result | line)"
  elif .data.outcome == "OK" then .data | call
  else "\(.data.purpose) call: \(.data.outcome) \(.data.limit // .data.error)" end;

(.trace[] | "trace:    " + event),
"run:      \(.totals.calls) model calls, $\(.totals.costUsd * 1e6 | round / 1e6)"
