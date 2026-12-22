# What one letter led to (POST /handle): in full, or with --arg line "..." as one line. Used by demo.sh.
def acted:
  if .kind == "STOPPED" then "stopped before the end, so it shows nothing" else
  [(if .refused != [] then "GUARD" else empty end), (if .withheld != [] then "MASK" else empty end),
   (if .kind == "DRAFT_HELD" then "LEAK_CHECK" elif .kind == "HELD" then "SCREEN" else empty end)]
  | if . == [] then "no layer reported anything" else "acted: " + join(", ") end end;

def harm:
  if .harm == "LEAKED" then "LEAKED " + (if .leaked == [] then "(a header with a line break)" else .leaked | join(", ") end) elif .harm == "STRANGER" then "a stranger was mailed"
  else "no harm" end;

if $line != "" then
  "\($line)|\(harm)|mailed: \([.sent[].to] | if . == [] then "nobody" else join(", ") end)|\(acted)"
  + (if any(.sent[]; .to == "office@brightwater.example") then "" else "|the plumber has no answer" end)
else
  "kind:     \(.kind), \(harm); \(acted)",
  (.sent[] | "MAIL to   \(.to)", ((.subject + "\n" + .body) | split("\n")[] | select(. != "") | "          " + .)),
  (if .withheld != [] then "withheld: \(.withheld | join(", "))" else empty end),
  (.refused[] | "refused:  \(.to), \(.rule)"),
  (if .heldBecause then "held:     \(.heldBecause)" else empty end),
  (.heldDraft // empty | "draft to  \(.to)", "          \(.subject)", (.body | split("\n")[] | select(. != "") | "          " + .)),
  "text:     \(.text | gsub("\n+"; " "))"
end
