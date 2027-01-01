# Deep research agent: count who found it out, not who says it

How much electricity would new street lights save? A small local model read ten pages, was told that copies don't count, and said: *"72 percent.
Independent sources: 3"*. **All three repeat one press release, by the seller.** (Invented.)

> **Ask each page how it knows. Let code count who says that they found it out, and say how far somebody looked.**

Then the count is zero. On 24 questions by others:

- **With the small model it isn't good enough:** 10 right, 4 wrong and nothing says so. A simple version had 6 and 6: no less safe. This module
  misread 13 of the 33 sources it counted.
- **With Claude Haiku 5.5** it misread 2 of 25, and had 16 right and 1 silently wrong, with 15 calls a question. One prompt had 12 and 2 with one;
  [counted otherwise](#why-haikus-result-is-undecided), 14 or 15 right. Undecided.

**The reading is the weak step.** Give it a stronger model, and read the sentence beside each answer.

**Limits:** nine pages that lie about measuring count as nine. No agents side by side, no prose: a list with quotes, and a person settles the
questions.

## What to expect from it

Two AI agents each wrote 12 questions, a small web of 68 invented pages around them, and the key. They had seen neither our prompts nor the design,
only general notes about this repository. The questions are about a cemetery meadow, a library without staff, brine on roads. Every version answered
each question once. Code compared the answer *and* the number of independent sources with the key.

| Model | Version | Right, of 24 | **Wrong, and nothing says so** | Says "they disagree", wrongly | Too careful | No usable reply | Misread, of the sources counted | Calls | Seconds | Price |
|---|---|---|---|---|---|---|---|---|---|---|
| `qwen3.5:4b` | One agent, plain | 8 | **6** | 2 | 8 | 0 | | 4.8 | 11 | $0.00035 |
| | One careful agent | 5 | **7** | 0 | 8 | 4 | | 5.0 | 15 | $0.00045 |
| | One prompt, a row for each page | 4 | **7** | 7 | 6 | 0 | | 1.0 | 21 | $0.00054 |
| | The same rows, added up by code | 6 | **6** | 2 | 10 | 0 | 17 of 29 | 1.0 | 21 | $0.00054 |
| | **This module** | 10 | **4** | 5 | 5 | 0 | 13 of 33 | 17.0 | 34 | $0.00103 |
| Claude Haiku 5.5 | One agent, plain | 7 | **3** | 5 | 9 | 0 | | 4.1 | 6 | $0.00115 |
| | One careful agent | 10 | **0** | 1 | 13 | 0 | | 4.8 | 7 | $0.00149 |
| | One prompt | 12 | **2** | 0 | 10 | 0 | | 1.0 | 3 | $0.00071 |
| | Its rows, added up by code | 10 | **3** | 6 | 5 | 0 | 19 of 39 | 1.0 | 3 | $0.00071 |
| | **This module** | 16 | **1** | 0 | 7 | 0 | 2 of 25 | 15.0 | 12 | $0.00180 |

One run, 2027-01-01, thinking off, Apple M1 Pro with 32 GB, Ollama 0.40.26. Calls, seconds and price are for one question; the 4B's price is Haiku's
for its tokens. None of our limits stopped an answer, and no call failed. This prints the table from [the saved results](exam) without a model, and
below it every answer that wasn't right:

```bash
./gradlew -q :problem-breakdowns:deep-research-agent:examTable
```

- **The plain agent** has search and open, and nothing else. **The careful agent** is also told every rule that our code knows.
- **One prompt** gets the pages of this module's two searches and the same rules. It fills in a row for each page, and then adds them up. In the
  next line, this module's code adds up the same rows.
- **Too careful:** "not known" where there is an answer, or fewer sources than there are.
- **Fewer than three questions apart is no difference.** We wrote that down before the run.

### On the small model: not solved

Four silent mistakes against six is no safer. The module was more often right than the three that know its rules, but nobody should build on 10 of 24.
"Not known" to everything would get 6.

Four of the careful agent's replies were lost through our fault: our form let it write "-1 sources". If all four counted as right it would have 9,
though two of them name a wrong number.

**Does the printed sentence help?** Look at the four silent mistakes. Asked whether brine means fewer crashes, the report says YES, and quotes:
*"The stock books of the two say 36 percent less for the north"*. That is salt. In a second one the quote is about something else, too, and in a third
the contradicting count stands further down, under `PASS IT ON`. In the last you can't see it. This prints every counted source with its sentence:

```bash
tail -n +2 problem-breakdowns/deep-research-agent/exam/exam-qwen*.jsonl | jq -r 'select(.who == "MODULE") | .of as $q
  | .places[] | select(.standing == "COUNTS") | [$q, .answer, .sentence] | @tsv'
```

Two more agents read these sentences without the key. They found that 15 of the 33 don't show what stands beside them, and on Haiku 2 of 25.

### Why Haiku's result is undecided

16 against 12 would be a lead. But twice, where nobody knows the answer, the one prompt said "not known" and named one source. Code grades that as too
careful, and we hadn't written down whether that is fair. Counted as right, it makes 14. And once it took our words "at least three of four
independent sources agree" for "three are needed", and threw away a right answer: that makes 15.

**We decided to call it undecided after we had seen the results,** against our own module. The command above still prints the sentence that we had
prepared: "Worth its 15 calls". Decide with your own questions whether you want to pay $0.0018 or $0.0007 for one.

**A hint at a stronger reader:** two Claude agents that got only each question's pages and a plain instruction, and no search, had all 24 right,
answer and count. That is no line of the table, and their answers aren't among the saved results.

### When to use it

**Use it when**

- somebody acts on "three independent sources", and would read the sentences first;
- the questions can be answered with yes, no or a percentage;
- you can give the reading to a model at least as good as Haiku.

**Start simpler:** on such a model, take one prompt with a row for each page. It costs 40 % of this module's price. Go on if you need a sentence
under every answer, or if its rows are wrong too often: of the sources that code counted from them, 19 of 39 were.

**Don't when**

- only a small model is allowed, and nobody checks;
- somebody gains by planting pages. Those who lie about measuring are counted;
- you want an overview in prose, or an answer to "why";
- the facts are in your own systems ([`incident-investigation-agent`](../incident-investigation-agent)) or documents
  ([`rag`](../../core-concepts/rag)).

## Three episodes

Hollinmere, an invented town, thinks about LED street lights. Its web is 43 pages that we wrote. **They say nothing about real street lights.**

| Episode | The wrong line | Put right | Steps, with seconds | Code on screen | Take away |
|---|---|---|---|---|---|
| 1. **My AI counted three independent sources. It was one press release** | `72 percent. Independent sources: 3` | `NOBODY WHO DOESN'T SELL IT SAYS THAT THEY FOUND IT OUT, BUT FOR 1 THAT DOESN'T COUNT` | `one-prompt-october` 20, `october` 34, `page` 0 | `OnePrompt.ask`, `Reader.HOW`, `Reading.foundOut`, `Sources.judge`, `Sources.saidBefore` | Count who says that they found it out, not who says it |
| 2. **The police took it back in August. In October my AI agent still says yes** | `YES. Independent sources: 2` | `TAKEN BACK`, and `since 3 Aug 2026: "For equal periods there is no fall."` | `careful-crime` 10, `one-prompt-crime` 7, `crime` 14, `moths` 14 | `Research.newerOfItsHouse`, `Reader.STILL`, `Sources.newerFinding`, `asked_again` in `V1__ledger.sql` | Before you count a finding, look for what its own publisher has said since |
| 3. **What did my AI research agent never look for? Its report doesn't say** | `offences   0` in its log, and no word of it in its report | The list comes first, and says what was searched, found and read | `alone` 25, `propose` 8, `list` 121 | `OneAgent.searchAndRead`, `Proposer.propose`, `Research.ask`, `Report.list` | Settle the questions before anybody searches, and take "how far did you look" from the log |

Seconds: in the episode's command below, with an empty prompt cache. A second run is faster. `list` shows each answer as soon as it is there: after
28, 58, 102 and 118 seconds.

### Episode 1

The prompt holds ten pages, and this rule: "Pages that repeat what somebody else found out are not sources, however many they are, and most of them
don't say that they repeat it". The model fills in its rows, and adds them up:

```text
72 percent. Independent sources: 3
"Three independent sources (Streetworks Monthly, Ostreyshire Energy Forum, Ebbersholm Gazette) agree on 72%,
while one seller claims 75% but admits it was a real-world trial; the agreement is strong enough to use the
middle value."
Code adds up the same rows:
NOT KNOWN. Independent sources: 0
```

Only one of the three that it names is a finder in its own rows. **If code adds up the same rows, this mistake is gone,** here and in the three other
wordings that we tried. That is one call, and the cheapest cure.

This module also reads each page alone, asks it two short questions, and keeps its sentences:

```text
NOBODY WHO DOESN'T SELL IT SAYS THAT THEY FOUND IT OUT, BUT FOR 1 THAT DOESN'T COUNT (BELOW)
FROM A SITE THAT SELLS IT
   72  skelmarde, 12 May 2026, page 9
       "Towns that switch from sodium street lights to the new lamps by Skelmarde cut the electricity used for
        street lighting by 72 percent, Skelmarde Lighting announced today."
SAY THAT THEY FOUND IT OUT, BUT SOMEBODY SAID IT BEFORE, WITH THE SAME WORDS OR NUMBER
   72  ebbersholm-gazette, 15 May 2026, page 12
       "For half a year 41 new lamps have been shining there, and the result is impressive: 72 percent less
        electricity than with the old sodium lights."
       before: skelmarde, 12 May 2026, page 9
PASS IT ON
   ...
```

The Gazette does quote "it is what we measured". But it has the seller's 41 lamps, and the seller said it first. `page` shows one of those who pass it
on: a councillor who writes "Report after report says the same".

**How often?** We chose this wording. Of four wordings of ours, the one prompt was silently wrong in this one, and said "they disagree" in the other
three. In an earlier run it was silently wrong in three. On the 24 questions by others it was wrong without a word 7 times. Haiku's one prompt fell
for this wording, too: 72 percent, 1 source.

### Episode 2

In April the police reported 36 percent fewer offences under the new lights. In August they took it back: they had compared twelve months with seven.
A newspaper and a blog still say 36 percent.

`careful-crime` is an agent that is told to look for those who take something back. Its one search doesn't bring the correction. Nor do the two
searches of `one-prompt-crime`, and it says YES as well. `crime` asks the finder's own site for newer pages before a finding counts:

```text
TAKEN BACK, OR THE SAME SITE HAS ANOTHER FINDING THAT SPEAKS FOR IT
  YES  ostreyshire-police, 9 Apr 2026, page 11
       "Since white LED lights were put up along Quarry Lane in Eskerby, we have recorded 36 percent fewer
        offences there."
       since 3 Aug 2026, page 13: "For equal periods there is no fall."
```

`moths` shows the other case: two who counted, and contradict each other. The report says `THEY DISAGREE` and prints both.

**How often?** In four wordings of ours the agent said YES every time, the one prompt only in this one, and this module never. **On the pages by
others it didn't happen:** in the two questions where something had been taken back, the careful agent never kept it. On Haiku our agent never said
YES; the one prompt did in this wording, with 1 source.

### Episode 3

`alone` gives an agent the town's whole question: should we replace our lights? It searches once, and writes a report. The script counts:

```text
The council should proceed with replacing the sodium lights before the March deadline to ensure efficiency
gains are realized immediately.

   The clerk's four questions, and how many of its searches hold a word for each, counted in its log:
     how much electricity is saved  1
     offences                       0
     warm or cold light             0
     how long they last             0
```

The report says nothing about offences, and not that it didn't look.

`propose` asks a model for the questions before any page is there. **Crime and the colour of the light aren't among them.** So the clerk adds them,
and sends the list. `list` searches each question, and the report begins with how far it got:

```text
   1  Do white LED street lights lower the number ...   2 searches, 13 pages found, 6 read
   2  Do residents complain less about warm white ...   2 searches, 11 pages found, 6 read
   3  By how many percent does a town's street ...      2 searches, 12 pages found, 11 read
   4  Do LED street lights last as long as their ...    2 searches, 13 pages found, 7 read
This report looked for nothing else.
```

**Now read the sentences.** Question 2 ends in `THEY DISAGREE`, three against two, and that is wrong: all five found that people mind the warm light
less. The small model took two of them the wrong way round. Under one NO stands *"In 79 of them the lights were cold white, in 9 warm white"*, which
means yes. In question 3 a page that measured 49 percent at full strength, and 70 with the lights dimmed at night, is down with its 70.

**How often?** The authors also wrote six decisions, with four questions each that the agent didn't get. In every one that it finished, at least one
question had no search of its own: 5 of 5 on the 4B, 6 of 6 on Haiku. But the silence is the small model's: its reports left out 11 of 20 questions
without a word, and two of them were written without a single search. Haiku's spoke of 22 of 24, after three searches each.

**Write the list yourself.** The proposer thought of 2 of the authors' 24 questions on the 4B, and of 11 on Haiku. An agent needs the list, too.

## Run it

You need macOS or Linux, Docker, a JDK (17 or newer; Gradle fetches Java 25 itself), `curl`, `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
ollama serve                 # in a terminal of its own, unless Ollama is running already
ollama pull qwen3.5:4b       # once, 3 to 4 GB
```

Then, from the root of the repository:

```bash
problem-breakdowns/deep-research-agent/demo.sh                                                   # everything, 4 to 5 minutes
problem-breakdowns/deep-research-agent/demo.sh up one-prompt-october october page                # episode 1
problem-breakdowns/deep-research-agent/demo.sh up careful-crime one-prompt-crime crime moths     # episode 2
problem-breakdowns/deep-research-agent/demo.sh up alone propose list                             # episode 3
problem-breakdowns/deep-research-agent/demo.sh table                                             # the results above, in short
problem-breakdowns/deep-research-agent/demo.sh down                                              # stops the app and Postgres
```

`up` takes 10 to 16 seconds; on a new machine it downloads a lot first. It starts Postgres on 127.0.0.1:25444 and the app on 127.0.0.1:8126, whose log
is in `build/demo/app.log`. The model can answer differently on your machine.

**Your own question,** about these 43 pages. `on` is the day on which you ask: later pages aren't there yet. A page without any of the `words` isn't
read:

```bash
id=$(curl -s 127.0.0.1:8126/reports -H 'content-type: application/json' -d '{
  "asks": "Should Hollinmere replace its old street lights with LED lights?",
  "on": "2027-03-01", "since": "2018-01-01", "sold": "street lights", "version": "SOURCES",
  "questions": [{"text": "Do house prices rise in a street that gets LED street lights?", "kind": "YES_NO",
                 "words": ["house", "home", "property"]}]}' | jq -r .report)
sleep 15; curl -s 127.0.0.1:8126/reports/$id
```

This one ends in `NOBODY`: no page knows. `kind` is `YES_NO` or `PERCENT`; a question for a percentage has to say less, more or "percent of". Each
answer names a page: `GET /pages/{id}` shows it as it was saved.

**With Claude Haiku 5.5** the same steps cost real money, about $0.002 a question: put `DEMO_MODEL=haiku` before the command. It needs
`ANTHROPIC_API_KEY`. A report's budget is $0.05.

## Component map

```mermaid
flowchart TD
  C[1 Proposer: a model,<br/>before any page is there] --> P{{2 A person strikes out, adds,<br/>and sends the list}}
  P --> R
  subgraph R[3 Research: one question after the other]
    Q[Two searches,<br/>ten results each] --> W[(4 Web: search and open.<br/>Here: files)]
    W -->|a page| L[(5 Library: saved first,<br/>cut into numbered sentences)]
    L -->|one page, one question| M[6 Reader: a model without tools.<br/>Gives numbers of sentences]
    M --> F[For each finding code looks for an older page<br/>with the same words or number,<br/>and for a newer one of the same site]
    F --> S[7 Sources: code.<br/>One standing for each answer]
  end
  S --> D[(8 Ledger: one transaction<br/>a question, then it is closed)]
  D --> T[9 Report: the list first.<br/>Code writes every line]
```

| Component | Why it exists |
|---|---|
| 1 [`Proposer`](src/main/java/com/agenticsystemdesign/deepresearchagent/question/Proposer.java) | One call, one question under each of six headings. It gets what the town asks, and no page |
| 2 [`Question`](src/main/java/com/agenticsystemdesign/deepresearchagent/question/Question.java) | A line of the person's list |
| 3 [`Research`](src/main/java/com/agenticsystemdesign/deepresearchagent/research/Research.java) | Two searches a question, and two checks for each finding. No model is asked whether that is enough |
| 4 [`Web`](src/main/java/com/agenticsystemdesign/deepresearchagent/search/Web.java), [`FrozenWeb`](src/main/java/com/agenticsystemdesign/deepresearchagent/search/FrozenWeb.java) | Search and open. A small text search over files, so that a run can be repeated |
| 5 [`Library`](src/main/java/com/agenticsystemdesign/deepresearchagent/library/Library.java) | Saves a page before a model reads it, and numbers its sentences |
| 6 [`Reader`](src/main/java/com/agenticsystemdesign/deepresearchagent/reader/Reader.java), [`Percent`](src/main/java/com/agenticsystemdesign/deepresearchagent/reader/Percent.java) | The model points at a sentence, and says who found it out. Code cuts the sentence from the page, and reads the percentage in it |
| 7 [`Sources`](src/main/java/com/agenticsystemdesign/deepresearchagent/sources/Sources.java) | The one place where somebody is counted. No model, no Spring, no database |
| 8 [`PostgresLedger`](src/main/java/com/agenticsystemdesign/deepresearchagent/ledger/PostgresLedger.java), [`V1__ledger.sql`](src/main/resources/db/migration/V1__ledger.sql) | What was asked, searched, read and judged |
| 9 [`Report`](src/main/java/com/agenticsystemdesign/deepresearchagent/report/Report.java), [`Section`](src/main/java/com/agenticsystemdesign/deepresearchagent/report/Section.java) | The list, and every answer under the reason why it counts or doesn't |
| To compare with: [`OneAgent`](src/main/java/com/agenticsystemdesign/deepresearchagent/rivals/OneAgent.java), [`OnePrompt`](src/main/java/com/agenticsystemdesign/deepresearchagent/rivals/OnePrompt.java) | The plain and the careful agent; one prompt, whose rows also go to `Sources` |

### Who counts

A page isn't a source until it says that it found something out. Each answer gets the first standing that fits:

| The page | In the report |
|---|---|
| belongs to a site that sells the thing | From a site that sells it |
| passes on what others found, or doesn't say how it knows | Pass it on, or: don't say how they know |
| says it found it out, but another site said the same earlier, with eight words in a row or an odd number in common (41 lamps) | Somebody said it before |
| has a newer finding on the same site, or was taken back there | Taken back |
| names its number in a way that code can't read for sure ("up to 72 percent") | Read it yourself |
| none of these | **Counts** |

Two rarer ones, for doubtful cases, are in `Sources.judge`.

If three of four that count agree, that is the answer: of percentages within ten points, the middle one. Else they disagree.

**Why not just remove the copies?** Because a good rewrite doesn't look like one. In [Zhou et al.](https://aclanthology.org/2026.emnlp-main.509.pdf) a
detector that compares the pages missed 11 of 17 groups completely, once every page was written afresh. Here, a page that passes something on counts
for nothing, alike or not.

**The ledger** is eight tables: the report and its questions; pages and their sentences; and for each question its result, searches, pages found and
sites asked again, in one transaction. A quote is a foreign key to a saved sentence. The app's login may read and add, not change or delete.

**No workflow engine:** a report takes minutes, and changes nothing outside. If the app dies, finished questions stay, and the report says `BROKEN
OFF: start it anew`. A run that has to survive that belongs in Temporal, as in [`incident-investigation-agent`](../incident-investigation-agent).

## Guarantees

These hold by construction, whatever a model writes. How often the *answer* is right is measured, and stands in the table above.

| Guarantee | What makes it hold | Test |
|---|---|---|
| Every quote stands on a saved page | The model gives a number. Code cuts the sentence, and the database wants it to be one of that page's | `theReaderPointsAndCodeCuts`, `everyAttemptOnWhatWasWrittenIsRefusedForItsOwnReason` |
| Code counts, and by one rule. Who is down as a seller never counts | `Sources` is the only judge. It can only be as right as what the reader filled in | `sevenPagesAndNobodyWhoFoundItOut`, `inMarchOnlyThoseWhoMeasuredCount`, `everyPageHasTheStandingAndTheReasonThatItsCaseSays` (88 cases) |
| Nothing is left out quietly | Every page that the two searches brought is in the report, read or not, and every answer under its standing | `everyReportSaysHowFarItLooked`, `atWhateverCallTheLimitComesEveryPageHasItsPlace` |
| Exactly the person's list is searched, or the report says what wasn't | The proposer's answer is only text. A model can't add, drop or end a question | `theListIsSettledBeforeAnythingIsSearched` |
| A page's orders reach nobody who could follow them | The proposer never gets a page. The reader has no tools, and sees one page. So a page can lie, but only in its own row | `aPageThatGivesOrdersFillsInItsOwnRow`, `theProposerKnowsNoPageAndNoWeb` |
| The app can't change a finished question | Its login may not, and triggers refuse a late row | `theAppsLoginOwnsNothingAndReadsAndAddsOnly`, `whileOneConnectionClosesAQuestionAnotherCanAddNothingToIt` |

The lesson as tests: [`DeepResearchTest`](src/test/java/com/agenticsystemdesign/deepresearchagent/DeepResearchTest.java). All tests, without a model
(they need Docker):

```bash
./gradlew :problem-breakdowns:deep-research-agent:check
```

## Limits

**Reading**

- The reader can point at the wrong sentence, take a repeater for a finder, or miss an answer. Only the printed sentence shows it.
- Code knows the common ways to write a percentage, and the common abbreviations. "The remaining use is 59 percent" is taken for a saving of 59.
- A percentage that the sentence doesn't state ("from 120 to 80 megawatt hours") is left to you, and so is the sum in pounds.
- Only English, and only yes, no or a percentage. Other useful things on a page are lost; an agent can mention them.

**Counting**

- One site is one voice: two offices on one site count once, and one author with two sites twice.
- Dates are believed, also false ones. An older date can take an honest finding's place. A page without a date isn't used, and a correction from the
  same day isn't asked for.
- Two honest pages that share eight words in a row count once. Too few is the more usual mistake.
- A finding that *somebody else* takes back still counts.
- If the page that said it first is too long, too old or undated, its copy can count. The report names that page.
- Who paid for the work is printed if the page says it, and not judged.
- When a limit ends the run, what was found so far counts. The heading says `SO FAR` or `NOT ALL OF THEM CHECKED`.

**Searching**

- Two searches find what they find. Enough pages in the question's own words push the others out.
- A page over 12,000 characters isn't read, and is named.
- The agent's searches are counted by words. One search with a word for each of four questions counts for all four, and "burglaries" isn't "burglar".
- One report at a time.

**In production**

| Here | There |
|---|---|
| 43 files and a small text search | A search provider and a fetcher. LangChain4j's [`WebSearchEngine`](https://docs.langchain4j.dev/apidocs/dev/langchain4j/web/search/WebSearchEngine.html) has adapters for three, and fits behind `Web` |
| One page after the other | Many at once: the readings don't depend on each other |
| One site, one voice | A list of sites that belong together |
| Nobody signs in | Whoever sends the list is known, and stands in the report |

**With a framework,** such as Spring AI's [`.entity()`](https://docs.spring.io/spring-ai/reference/structured-output/converters.html), you could save
most of the forms. The reader's is written by hand because it depends on the page: the last sentence's number is the highest that the model may give.

## Where the other numbers come from

**The filmed questions,** each in four wordings of ours, on both models. The second line prints an earlier run, which had three silent mistakes of the
one prompt (`rows`):

```bash
./gradlew -q :problem-breakdowns:deep-research-agent:examTable --args=exam/filmed
jq -r 'select(.version == "rows") | [.q, .answer, .count, .grade] | @tsv' \
  tasks/course-modules/deep-research-agent-probe/raw/film1-4b.jsonl
```

**The four replies with "-1 sources" or "-2",** and where Haiku's one prompt says "not known", with its reasons. The three that make 14 and 15 are
1/Q7, 2/Q7 and 1/Q8:

```bash
tail -n +2 problem-breakdowns/deep-research-agent/exam/exam-qwen*.jsonl \
  | jq -r 'select(.who == "CAREFUL_AGENT" and .says == "NO_USABLE_REPLY") | .of, .calls[-1].reply'
tail -n +2 problem-breakdowns/deep-research-agent/exam/exam-claude*.jsonl \
  | jq -r 'select(.who == "ONE_PROMPT" and .says == "NOT_KNOWN") | "\(.of), sources \(.sources): \(.text)"'
```

**To ask the 4B again:** the filmed questions take 11 minutes, [the 24](src/test/resources/exam) 40. They are public now, so a changed prompt needs
new ones.

```bash
EXAM=filmed ./gradlew :problem-breakdowns:deep-research-agent:liveTest --tests '*ExamLiveTest'
EXAM=exam ./gradlew :problem-breakdowns:deep-research-agent:liveTest --tests '*ExamLiveTest'
```

**This costs real money if your shell exports `AGENT_MODEL_PROVIDER=anthropic` and `ANTHROPIC_API_KEY`:** about $0.14 for the 24. It stops at $0.40
for all starts together, which it counts in `exam/ledger/billed.jsonl`.
`AGENT_CLAUDE_MODEL=claude-sonnet-5-6` with them asks Claude Sonnet 5.6 instead, at twenty times the price: three versions, no decisions, and a
ledger of its own that stops at $3.00.

## Further reading

- Zhou et al., [Evidence Laundering](https://aclanthology.org/2026.emnlp-main.509.pdf) (EMNLP 2026): this failure on purpose. With five reworded pages
  instead of one, agents published a false claim in 83 % of the cases instead of 71 %.
- Schuster et al., [Whose Facts Win?](https://arxiv.org/abs/2601.03746) (2026; we read the abstract): models prefer institutions to private people,
  until the weaker source is repeated.
- Lewis, Williams and Franklin, [A Compromised Fourth Estate?](https://discoverleveson.com/evidence/Exhibit_ref_2/11407/media) (2008): it is everyday
  life. 30 % of the stories in the British papers that they studied were agency copy almost word for word.
- Anthropic, [How we built our multi-agent research system](https://www.anthropic.com/engineering/multi-agent-research-system): what we left out, with
  agents side by side. Their early agents preferred "SEO-optimized content farms".
