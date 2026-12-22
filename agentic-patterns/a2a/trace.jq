# One line per event of a desk run's trace (GET /runs/{id}). Used by demo.sh. States that repeat are shown once.
def short: .[0:8];

def line:
  if .kind == "SEND" then "SEND       message \(.data.messageId | short)"
  elif .kind == "EVENT" then "  <- \(.data.state)"
  elif .kind == "OUTCOME" then "OUTCOME    \(.data.kind)\(if .data.why then ": \(.data.why)" else "" end)"
  elif .data.taskId then "\(.kind)  task \(.data.taskId | short)"
  else "  \(.kind)\(if .data.why then " \(.data.why)" else "" end)" end;

[.trace[] | "trace:  " + line] | reduce .[] as $l ([]; if .[-1] == $l then . else . + [$l] end) | .[]
