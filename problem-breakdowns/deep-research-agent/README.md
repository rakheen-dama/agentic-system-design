# Deep research agent: count who found it out, not who says it

How much electricity would new street lights save? A small local model read ten pages, was told that copies don't count, and said: *"72 percent.
Independent sources: 3"*. **All three repeat the seller's press release.** (Invented.)

> **Ask each page how it knows. Count only who found it out.**

This module reads each page alone, and code counts. On 24 questions by others:

- **Small model (`qwen3.5:4b`): nobody is good enough.** 10 right, 4 wrong with no sign of it; the others at most 8, at least 6.
- **Claude Haiku 5.5:** 16 and 1, one prompt 12 and 2: [undecided](#why-haikus-result-is-undecided).
- **Claude Sonnet 5.6:** 16 and 1 again. **[One prompt did better](#why-this-module-falls-behind-on-sonnet): 19 and 0, for one call, not 15.**
  One careful agent, too: 20 and 1.

**With a strong model, don't build this.** Put the rule into one prompt, with a row for each page, or let one agent search. From Haiku to Sonnet both
got better, this module didn't.

**What it still has** is built in, no rate: each quote is a sentence of a saved page, a finished report can't be changed and says what wasn't read.

**Limits:** two fixed searches. Nine pages that lie count as nine.

## What to expect from it

Two AI agents each wrote 12 questions, a small web of 68 invented pages around them, and the key. They had seen neither our prompts nor the design,
only general notes about this repository. Each version answered each question once. Code compared the answer with the key, and the number of
independent sources: none, one, or more than one. **Two, three or four are the same there;** the column "With the exact number" is
[stricter](#where-the-other-numbers-come-from).

| Model | Version | Right, of 24 | With the exact number | **Wrong, and nothing says so** | Says "they disagree", wrongly | Too careful | Misread, of the sources counted | Calls | Seconds | Price |
|---|---|---|---|---|---|---|---|---|---|---|
| `qwen3.5:4b` | One agent, plain (without the fix) | 8 | 8 | **6** | 2 | 8 | | 4.8 | 11 | $0.00035 |
| | One careful agent | 5 | 4 | **7** | 0 | 8 | | 5.0 | 15 | $0.00045 |
| | One prompt, a row for each page (the rival) | 4 | 2 | **7** | 7 | 6 | | 1.0 | 21 | $0.00054 |
| | The same rows, added up by code | 6 | 4 | **6** | 2 | 10 | 17 of 29 | 1.0 | 21 | $0.00054 |
| | **This module** | 10 | 7 | **4** | 5 | 5 | 13 of 33 | 17.0 | 34 | $0.00103 |
| Claude Haiku 5.5 | One agent, plain | 7 | 5 | **3** | 5 | 9 | | 4.1 | 6 | $0.00115 |
| | One careful agent | 10 | 8 | **0** | 1 | 13 | | 4.8 | 7 | $0.00149 |
| | One prompt (the rival) | 12 | 10 | **2** | 0 | 10 | | 1.0 | 3 | $0.00071 |
| | Its rows, added up by code | 10 | 7 | **3** | 6 | 5 | 19 of 39 | 1.0 | 3 | $0.00071 |
| | **This module** | 16 | 13 | **1** | 0 | 7 | 2 of 25 | 15.0 | 12 | $0.00180 |
| Claude Sonnet 5.6 | One careful agent | 20 | 16 | **1** | 0 | 3 | | 5.9 | 13 | $0.06172 |
| | One prompt (the rival) | 19 | 15 | **0** | 0 | 5 | | 1.0 | 6 | $0.01683 |
| | Its rows, added up by code | 18 | 14 | **1** | 0 | 5 | 1 of 25 | 1.0 | 6 | $0.01683 |
| | **This module** | 16 | 13 | **1** | 0 | 7 | 0 of 23 | 14.7 | 19 | $0.04155 |

One run each. The first two on 2027-01-01, thinking off; the 4B on an Apple M1 Pro with 32 GB, Ollama 0.40.26, its price Haiku's for its tokens.
**Sonnet a day later, when we knew the questions and the other results.** Prompts and counting were the same, but Sonnet always thinks before it
answers (here at the lowest effort). Calls, seconds and price are for one question. None of our limits stopped an answer, and no call failed. The
careful agent's 24 on the 4B include four replies that couldn't be used.

This prints the table from [the saved results](exam) without a model, and every answer that wasn't right:

```bash
./gradlew -q :problem-breakdowns:deep-research-agent:examTable                       # the 4B and Haiku
./gradlew -q :problem-breakdowns:deep-research-agent:examTable --args=exam/sonnet    # Sonnet
```

- **The plain agent** has search and open. **The careful agent** is also told every rule that our code knows.
- **One prompt** gets the pages of this module's two searches and the same rules, fills in a row for each page, and adds them up.
- **Too careful:** "not known" where there is an answer, or too few sources.
- **Fewer than three questions apart is no difference.** We wrote that down before the runs.

### On the small model: not solved

Four silent mistakes against six is no safer. With the exact number of sources the lead in right answers is gone, too: 7, and the plain agent 8.
**Here the reading is the weak step:** this module misread 13 of the 33 sources that it counted.

**Does the printed sentence help?** In three of the four silent mistakes. Asked whether brine means fewer crashes, the report says YES, and quotes:
*"The stock books of the two say 36 percent less for the north"*. That is salt.

### Why Haiku's result is undecided

Twice, where nobody knows the answer, the one prompt said "not known" and named one source (1/Q7, 2/Q7). Code grades that as too careful, and we
hadn't written down whether that is fair. Counted as right, it has 14 against our 16. And once it took our words "at least three of four independent
sources agree" for "three are needed" (1/Q8): 15. **We called it undecided after we had seen the results,** against our own module. The command
above still prints the sentence that we had prepared: "Worth its 15 calls".

### Why this module falls behind on Sonnet

"With a strong model, don't": that is what we had written down for such a result. Three questions apart is the least that we count. The one prompt is
just that far ahead, and with the exact number only two; the agent is four ahead, and three.

**It isn't the reading, it is the search.** By the key, this module misread none of the 23 sources that it counted. Its eight misses are the same
eight questions as on Haiku, and in each of them a page by somebody who found it out never came up. There are 40 such pages in all. Our two searches
are fixed, and bring 26 of them, whatever the model.

- **The agent words its own searches,** six a question. They brought 33 of the 40, and so it got six of our eight right. Its own four misses: twice
  it never found the second source, once it had it in its results and didn't open it, and once it counted a council that only passes a count on.
- **The one prompt gets our pages,** and misses five of the eight as we do. The other three it has right:
  - *Our rule.* One library found no more books missing. That a county did stood only in a newspaper and a magazine, and who passes something on never
    counts here. So our report says NO, with the county under `PASS IT ON`: its one silent mistake. The one prompt said "they disagree".
  - *Our code.* It doesn't dare to read the number in "were made in the hours without staff, or 19 percent", because of the "without".
  - *Luck.* It took a newspaper that doesn't say how it knows for the one who found it out.

So the next thing to try here is more searches, worded by the model. We haven't.

### When to use it

**With a strong model start with the one prompt,** for 40 % of this module's price, or with the careful agent, for half as much again on Sonnet.

**Use this module when**

- the record matters more than a few right answers: somebody has to find each sentence again on the page as it was read, and see what wasn't read;
- the questions can be answered with yes, no or a percentage, and somebody reads the sentences;
- the model is at least as good as Haiku.

**Don't when**

- you only want the right answer, and may use a strong model;
- only a small model is allowed, and nobody checks;
- somebody gains by planting pages;
- you want an overview in prose, or an answer to "why";
- the facts are in your own systems ([`incident-investigation-agent`](../incident-investigation-agent)) or documents
  ([`rag`](../../core-concepts/rag)).

## Three episodes

Hollinmere, an invented town, thinks about LED street lights. Its web is 43 pages that we wrote. **They say nothing about real street lights.**

| Episode | The wrong line | Put right | Steps, with seconds | Code on screen | Take away |
|---|---|---|---|---|---|
| 1. **My AI counted three independent sources. It was one press release** | `72 percent. Independent sources: 3` | `INDEPENDENT SOURCES: 0. NOT KNOWN.` | `one-prompt-october` 20, `october` 34, `page` 0 | `OnePrompt.ask`, `Reader.HOW`, `Reading.foundOut`, `Sources.judge`, `Sources.saidBefore` with `sameFinding` | Count who says that they found it out, not who says it |
| 2. **The police took it back in August. In October my AI agent still says yes** | `YES. Independent sources: 2` | `TAKEN BACK`, and `since 3 Aug 2026: "For equal periods there is no fall."` | `careful-crime` 10, `one-prompt-crime` 7, `crime` 14, `moths` 14 | `Research.newerOfItsHouse`, `Reader.STILL`, `Sources.newerFinding` | Before you count a finding, look for what its own publisher has said since |
| 3. **What did my AI research agent never look for? Its report doesn't say** | `offences   0` in its log, and no word of it in its report | The list comes first, and says what was searched, found and read | `alone` 25, `propose` 8, `list` 28 to its first answer, 121 in all | `OneAgent.LOOK_FOR_EVERYTHING`, `Proposer.propose`, `Report.list` | Settle the questions before anybody searches, and take "how far did you look" from the log |

Seconds: in the episode's command below, with an empty prompt cache. `list` shows each answer as soon as it is there.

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

Only one of the three, Streetworks Monthly, is a finder in its own rows, and code sees that the seller had the same words first. **If code adds up
the same rows, this mistake is gone,** here and in the three other wordings that we tried, for one call. It is no cure in general: on the 24
questions code's sums were silently wrong 6 times and the model's own 7 times, on Haiku 3 and 2, on Sonnet 1 and 0.

This module also reads each page alone, asks it two short questions, and keeps its sentences:

```text
INDEPENDENT SOURCES: 0. NOT KNOWN. 1 SAYS THAT THEY FOUND IT OUT, BUT DOESN'T COUNT (BELOW)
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

"Independent" means here: says that it found it out, doesn't sell it, said it first, and stands by it. The Gazette does quote "it is what we
measured" (on its page, not in the report). But it has the seller's 41 lamps, and the seller said it first. `page` shows a councillor who passes it
on: "Report after report says the same".

**How often?** We chose this wording. In three others the one prompt said "they disagree"; in an earlier run it was silently wrong in three of the
four. On the 24 questions by others it was wrong without a word 7 times. Haiku's fell for this wording, too: 72 percent, 1 source.

### Episode 2

In April the police reported 36 percent fewer offences under the new lights. In August they took it back: they had compared twelve months with
seven. A newspaper and a blog still say 36 percent.

`careful-crime` is an agent that is told to look for those who take something back. Its one search doesn't bring the correction. Nor do the two
searches of `one-prompt-crime`, and it says YES as well, also if code adds up its rows. `crime` asks the finder's own site for newer pages before a
finding counts:

```text
TAKEN BACK, OR THE SAME SITE HAS ANOTHER FINDING THAT SPEAKS FOR IT
  YES  ostreyshire-police, 9 Apr 2026, page 11
       "Since white LED lights were put up along Quarry Lane in Eskerby, we have recorded 36 percent fewer
        offences there."
       since 3 Aug 2026, page 13: "For equal periods there is no fall."
```

**The report stops there.** "No fall" is a finding as well, and the right answer is NO, from one source. In this wording the module doesn't get that
far, on either model: the newer page is only asked whether it takes the older one back. In the three other wordings it says NO.

As a postscript, `moths`: two who counted, and contradict each other. The report says `THEY DISAGREE` and prints both.

**How often?** In four wordings of ours the agent said YES every time, the one prompt only in this one, and this module never. **On the pages by
others it didn't happen:** in the two questions where something had been taken back, the careful agent never kept it. On Haiku only the one prompt
said YES, in this wording, with 1 source.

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

**Now read the sentences. By our own key only question 1 is right.** Question 2 ends in `THEY DISAGREE`, three against two, but all five found that
people mind the warm light less: under one NO stands *"In 79 of them the lights were cold white, in 9 warm white"*. Question 3 is wrong in the same
way. Question 4 finds nobody, though two towns looked into their repair books and say no: one was misread, the other never came up. **The list says
how far somebody looked, not what they missed.**

**How often?** The authors also wrote six decisions, with four questions each that the agent didn't get. In every one that it finished, at least one
question had no search of its own: 5 of 5 on the 4B, 6 of 6 on Haiku. But the silence is the small model's: its reports left out 11 of 20 questions
without a word, and two of them were written without a single search. Haiku's left out 2 of 24.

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

`up` takes 10 to 16 seconds; on a new machine it downloads a lot first. It starts Postgres on 127.0.0.1:25444 and the app on 127.0.0.1:8126, whose
log is in `build/demo/app.log`. The model can answer differently on your machine. `down` keeps the saved reports. To delete them, too: `docker
compose -f problem-breakdowns/deep-research-agent/compose.yaml down -v`.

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

This one ends in `INDEPENDENT SOURCES: 0. NOT KNOWN`: no page knows. The other `kind` is `PERCENT`; such a question has to say less, more or
"percent of". `GET /pages/{id}` shows a page as it was saved.

**With Claude Haiku 5.5** a question costs about $0.002 of real money: put `DEMO_MODEL=haiku` before the command. It needs `ANTHROPIC_API_KEY`.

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
| 1 [`Proposer`](src/main/java/com/agenticsystemdesign/deepresearchagent/question/Proposer.java) | Six questions in one call, from what the town asks and no page |
| 2, 3 [`Question`](src/main/java/com/agenticsystemdesign/deepresearchagent/question/Question.java), [`Research`](src/main/java/com/agenticsystemdesign/deepresearchagent/research/Research.java) | The person's list: two searches a question, and two checks for each finding. No model is asked whether that is enough |
| 4 [`Web`](src/main/java/com/agenticsystemdesign/deepresearchagent/search/Web.java), [`FrozenWeb`](src/main/java/com/agenticsystemdesign/deepresearchagent/search/FrozenWeb.java) | Search and open. Here over files, so that a run can be repeated |
| 5 [`Library`](src/main/java/com/agenticsystemdesign/deepresearchagent/library/Library.java) | Saves a page before a model reads it, and numbers its sentences |
| 6 [`Reader`](src/main/java/com/agenticsystemdesign/deepresearchagent/reader/Reader.java), [`Percent`](src/main/java/com/agenticsystemdesign/deepresearchagent/reader/Percent.java) | The model points at a sentence, and says who found it out. Code cuts it from the page, and reads its percentage |
| 7 [`Sources`](src/main/java/com/agenticsystemdesign/deepresearchagent/sources/Sources.java) | The one place where somebody is counted. No model, no Spring, no database |
| 8 [`PostgresLedger`](src/main/java/com/agenticsystemdesign/deepresearchagent/ledger/PostgresLedger.java), [`V1__ledger.sql`](src/main/resources/db/migration/V1__ledger.sql) | What was asked, searched, read and judged |
| 9 [`Report`](src/main/java/com/agenticsystemdesign/deepresearchagent/report/Report.java), [`Section`](src/main/java/com/agenticsystemdesign/deepresearchagent/report/Section.java) | The list, and every answer under the reason why it counts or doesn't |
| To compare with: [`OneAgent`](src/main/java/com/agenticsystemdesign/deepresearchagent/rivals/OneAgent.java), [`OnePrompt`](src/main/java/com/agenticsystemdesign/deepresearchagent/rivals/OnePrompt.java) | The agents, and the one prompt, whose rows also go to `Sources` |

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

**Why not just remove the copies?** A good rewrite doesn't look like one. In [Zhou et al.](https://aclanthology.org/2026.emnlp-main.509.pdf) a
detector that compares the pages missed 11 of 17 groups completely, once every page was written afresh.

**No workflow engine:** a report takes minutes, and changes nothing outside. If the app dies, finished questions stay, and the report says `BROKEN
OFF`. What must survive belongs in Temporal, as in [`incident-investigation-agent`](../incident-investigation-agent).

## Guarantees

These hold by construction, whatever a model writes. How often the *answer* is right is in the table above.

| Guarantee | What makes it hold | Test |
|---|---|---|
| Every quote stands on a saved page | The model gives a number. Code cuts the sentence, and a foreign key wants it to be one of that page's | `theReaderPointsAndCodeCuts`, `everyAttemptOnWhatWasWrittenIsRefusedForItsOwnReason` |
| Code counts, and by one rule. Who is down as a seller never counts | `Sources` is the only judge. It can only be as right as what the reader filled in | `sevenPagesAndNobodyWhoFoundItOut`, `inMarchOnlyThoseWhoMeasuredCount`, `everyPageHasTheStandingAndTheReasonThatItsCaseSays` (88 cases) |
| Nothing is left out quietly | Every page that the two searches brought is in the report, read or not, and every answer under its standing | `everyReportSaysHowFarItLooked`, `atWhateverCallTheLimitComesEveryPageHasItsPlace` |
| Exactly the person's list is searched, or the report says what wasn't | The proposer's answer is only text. A model can't add, drop or end a question | `theListIsSettledBeforeAnythingIsSearched` |
| A page's orders reach nobody who could follow them | The proposer never gets a page. The reader has no tools, and sees one page. So a page can lie, but only in its own row | `aPageThatGivesOrdersFillsInItsOwnRow`, `theProposerKnowsNoPageAndNoWeb` |
| The app can't change a finished question | Its login may read and add, not change or delete, and triggers refuse a late row | `theAppsLoginOwnsNothingAndReadsAndAddsOnly`, `whileOneConnectionClosesAQuestionAnotherCanAddNothingToIt` |

The lesson as tests: [`DeepResearchTest`](src/test/java/com/agenticsystemdesign/deepresearchagent/DeepResearchTest.java). All tests, without a model
(they need Docker):

```bash
./gradlew :problem-breakdowns:deep-research-agent:check
```

## Limits

**Reading**

- The reader can point at the wrong sentence, take a repeater for a finder, or miss an answer. Only the printed sentence shows it.
- Code knows the common ways to write a percentage, not all. "The remaining use is 59 percent" is taken for a saving of 59.
- A percentage that the sentence doesn't state ("from 120 to 80 megawatt hours") is left to you.
- Only English. What else a page is good for is lost.

**Counting**

- One site is one voice: two offices on one site count once, and one author with two sites twice.
- Dates are believed: a false, older date can take an honest finding's place. A page without a date isn't used, and a correction from the same day
  isn't asked for.
- Two honest pages that share eight words in a row count once.
- A finding that *somebody else* takes back still counts.
- If the page that said it first is too long, too old or undated, its copy can count. The report names that page.
- Who paid for the work isn't judged, only printed if the page says it.
- When a limit ends the run, what was found so far counts. The heading says `SO FAR` or `NOT ALL OF THEM CHECKED`.

**Searching**

- Two searches find what they find: of the 40 pages by somebody who found it out [they missed 14](#why-this-module-falls-behind-on-sonnet). And
  enough pages in the question's own words push the others out.
- A page over 12,000 characters isn't read, and is named.
- The agent's searches are counted by words: one search can count for four questions, and "burglaries" isn't "burglar".

**In production** a search provider and a fetcher take the place of the files, and sites that belong together need a list. LangChain4j's
[`WebSearchEngine`](https://docs.langchain4j.dev/apidocs/dev/langchain4j/web/search/WebSearchEngine.html) could go behind `Web`, if it can search one
site for newer pages; we haven't tried it.

## Where the other numbers come from

**The filmed questions,** in four wordings each, on the 4B and Haiku. The second command prints the one prompt's earlier run:

```bash
./gradlew -q :problem-breakdowns:deep-research-agent:examTable --args=exam/filmed
jq -r 'select(.version == "rows") | [.q, .answer, .count, .grade] | @tsv' \
  tasks/course-modules/deep-research-agent-probe/raw/film1-4b.jsonl
```

**The exact number of sources,** with each answer that it costs; the first number is the table's "right". With `found-by-search.jq` instead of
`exact-count.jq`: which of those 40 pages the searches brought.

```bash
D=problem-breakdowns/deep-research-agent
jq -nr -f $D/exam/exact-count.jq --slurpfile one $D/src/test/resources/exam/web-1.json \
  --slurpfile two $D/src/test/resources/exam/web-2.json $D/exam/exam-*.jsonl $D/exam/sonnet/exam-*.jsonl
```

**Every source that this module counted on the 4B, with its sentence.** Two agents without the key read them, too: 15 of the 33 don't show what
stands beside them, and on Haiku 2 of 25. Sonnet's 23 were only compared with the key.

```bash
tail -n +2 problem-breakdowns/deep-research-agent/exam/exam-qwen*.jsonl | jq -r 'select(.who == "MODULE") | .of as $q
  | .places[] | select(.standing == "COUNTS") | [$q, .answer, .sentence] | @tsv'
```

**To ask the 4B again:** 11 minutes for the filmed questions, 40 for [the 24](src/test/resources/exam). A changed prompt needs new ones.

```bash
EXAM=filmed ./gradlew :problem-breakdowns:deep-research-agent:liveTest --tests '*ExamLiveTest'    # or EXAM=exam
```

**This costs real money if your shell exports `AGENT_MODEL_PROVIDER=anthropic` and `ANTHROPIC_API_KEY`:** about $0.14 for the 24, and at most $0.40
for all starts together. With `AGENT_CLAUDE_MODEL=claude-sonnet-5-6` as well it asks Sonnet, for about $2.90 and at most $3.00.

## Further reading

- Zhou et al., [Evidence Laundering](https://aclanthology.org/2026.emnlp-main.509.pdf) (EMNLP 2026): this failure on purpose. With five reworded
  pages instead of one, agents published a false claim in 83 % of the cases instead of 71 %.
- Lewis, Williams and Franklin, [A Compromised Fourth Estate?](https://discoverleveson.com/evidence/Exhibit_ref_2/11407/media) (2008): everyday
  life. 30 % of the stories in the British papers that they studied were agency copy almost word for word.
