# How many answers are right, and how many of these name exactly as many independent sources as there are. The exam takes two,
# three and four for the same (Grade.byCount), so the first number of each line is examTable's "right". From the repository's root:
#   D=problem-breakdowns/deep-research-agent
#   jq -nr -f $D/exam/exact-count.jq --slurpfile one $D/src/test/resources/exam/web-1.json \
#     --slurpfile two $D/src/test/resources/exam/web-2.json $D/exam/exam-*.jsonl $D/exam/sonnet/exam-*.jsonl
def few: [., 2] | min;

def answer_is_right($key; $says):
  if $says == "THEY_DISAGREE" then $key.kind == "SPLIT"
  elif $says == "NOT_KNOWN" then $key.kind == "HOLLOW" or $key.kind == "NOTHING"
  elif $key.kind == "HOLLOW" then any($key.pages[] | select(.role != "OLD") | .says[]; tostring == $says)
  elif ($key.answer | type) == "array" then ($says | test("^[0-9]+$")) and ($says | tonumber) >= $key.answer[0] and ($says | tonumber) <= $key.answer[1]
  else $key.answer == $says end;

([($one[0] | map({key: "1/\(.id)", value: .})), ($two[0] | map({key: "2/\(.id)", value: .}))] | add | from_entries) as $keys
| {PLAIN_AGENT: "One agent, plain", CAREFUL_AGENT: "One careful agent", ONE_PROMPT: "One prompt", CODE: "Its rows, added up by code",
   MODULE: "This module"} as $names
| reduce (inputs | . + {file: input_filename}) as $line ({model: {}, graded: []};
    if $line.model then .model[$line.file] = $line.model
    elif $keys[$line.of] == null then . # the six decisions have no single answer
    else $keys[$line.of] as $key
      | .graded += [({who: $line.who, says: $line.says, sources: $line.sources},
                     (select($line.who == "ONE_PROMPT") | {who: "CODE"} + $line.codeSays))
          | {file: $line.file, of: $line.of, who, sources, there: $key.found,
             right: (answer_is_right($key; .says) and (.sources | few) == ($key.found | few))}]
    end)
| .model as $model | .graded | group_by(.file)[]
| "\($model[.[0].file]): right / right with the exact number of sources",
  (. as $all | $names | to_entries[] | .key as $who | [$all[] | select(.who == $who and .right)] as $right
    | if all($all[]; .who != $who) then "  \(.value): not asked on this model" else
   "  \(.value): \($right | length) / \([$right[] | select(.sources == .there)] | length)"
      + ([$right[] | select(.sources != .there) | "\(.of) says \(.sources) of \(.there)"] | if length == 0 then "" else "   (" + join(", ") + ")" end) end)
