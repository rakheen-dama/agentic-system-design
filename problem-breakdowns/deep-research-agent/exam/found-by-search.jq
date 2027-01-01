# Of the pages whose publishers found something out themselves (FOUND in the keys), how many did the searches bring? And at each
# question where one is missing: which never came up, and which came up and weren't opened. The one prompt gets the module's pages.
# From the repository's root:
#   D=problem-breakdowns/deep-research-agent
#   jq -nr -f $D/exam/found-by-search.jq --slurpfile one $D/src/test/resources/exam/web-1.json \
#     --slurpfile two $D/src/test/resources/exam/web-2.json $D/exam/exam-*.jsonl $D/exam/sonnet/exam-*.jsonl
([($one[0][] | {key: "1/\(.id)", value: .}), ($two[0][] | {key: "2/\(.id)", value: .})] | from_entries
  | map_values([.pages[] | select(.role == "FOUND") | "https://\(.site)/\(.id)"])) as $finders
| {MODULE: "This module's searches", CAREFUL_AGENT: "The careful agent's searches"} as $names
| reduce (inputs | . + {file: input_filename}) as $line ({model: {}, all: []};
    if $line.model then .model[$line.file] = $line.model
    elif $finders[$line.of] == null or $names[$line.who] == null then .
    else [$line.searches[].brought[]] as $brought
      | .all += [{file: $line.file, who: $line.who, of: $line.of, searches: ($line.searches | length), there: ($finders[$line.of] | length),
                  never: ($finders[$line.of] - $brought),
                  unopened: (if $line.who == "MODULE" then [] else ($finders[$line.of] - ($finders[$line.of] - $brought)) - $line.opened end)}]
    end)
| .model as $model | .all | group_by(.file)[]
| $model[.[0].file],
  (. as $all | $names | to_entries[] | .key as $who | [$all[] | select(.who == $who)] as $its
    | "  \(.value), \([$its[].searches] | add / ($its | length) * 10 | round / 10) a question: brought \([$its[] | .there - (.never | length)] | add) of \([$its[].there] | add)",
      ($its[] | select(.never + .unopened != []) | "    \(.of)" + (if .never == [] then "" else " never brought: " + (.never | join(", ")) end)
        + (if .unopened == [] then "" else " brought, but not opened: " + (.unopened | join(", ")) end)))
