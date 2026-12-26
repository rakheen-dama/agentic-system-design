# Memory: the assistant that sent us to a neighbour who no longer has the key

A piano tuner asks an assistant how to get in at Vera's. In June Vera wrote that her neighbour Ada keeps the key. In October she moved, and her new door has a code. An assistant with plain
notes says: *"You need to ring Ada's bell twice..."* It has noted the code too, but not which note is outdated.

> **Write down when a thing began. It ends where the next one begins.**

This module keeps a **customer file**: each fact points at the customer's own sentence, with its first day. The same question: *"You need to use the code 4417 on the street door."*

**But a simpler fix does as well or better: put everything the customer wrote, dated, into the prompt.** Of 64 unseen questions, a small model got 36 right from plain notes, 46 from the file
and 47 from the record. Wrong without warning: 23, 3 (6 more are flagged) and 13. A stronger model got 55 from the file, 62 from the record.

**So if the messages fit and your model is good, use the dated record.** With a file, people can see and correct what the assistant believes, and have a subject forgotten.

## What to expect from it

An AI agent that had seen neither prompts nor code wrote 8 customers with 91 messages, and 64 questions. To 16 of them the right answer is "nobody told us". One run:

| Version | Right, of 64 | No answer | Wrong, with an open remark | **Wrong, and nothing says so** | Prompt tokens | Seconds | Cost of 1,000 questions |
|---|---|---|---|---|---|---|---|
| **`qwen3.5:4b`** | | | | | | | |
| Plain notes, no dates (without the fix) | 36 | 5 | 0 | **23** | 573 | 1.5 | $0.04 |
| **The dated record (the rival)** | **47** | 4 | 0 | **13** | 1,103 | 5.0 | $0.12 |
| **The file, nobody corrects it** | **46** | 9 | 6 | **3** | 625 | 1.7 | $0.05 |
| The file, corrected by somebody who knows the answers | 52 | 7 | 0 | **5** | 607 | 1.6 | $0.05 |
| The file, "corrected" by somebody who doesn't read | 43 | 10 | 0 | **11** | 646 | 1.7 | $0.05 |
| **Claude Haiku 5.5** | | | | | | | |
| **The dated record (the rival)** | **62** | 2 | 0 | **0** | 1,723 | 1.1 | $0.24 |
| **The file, nobody corrects it** | **55** | 5 | 2 | **2** | 966 | 1.0 | $0.13 |

2026-12-26, Apple M1 Pro with 32 GB, one model call per question. One of Haiku's five "no answers" was a reply that couldn't be read. The local model's dollars are its tokens at Haiku's
price. [Two commands](#print-the-tables-or-sit-the-exam-again) print these tables without calling a model.

- **The judges were AI agents too.** Two of them read the answers without knowing which version gave them. They agreed on [249 of 252](exam/held-out-readers.csv), and the agent that ran the exam settled the other three,
  also without knowing the version: each such call can move a row by one.
- **64 questions are few.** On the small model, the file was right on 14 questions where the record wasn't, and the record on 15 where the file wasn't: no difference that 64 questions can show. On Haiku it was 2 against 9 (sign test, p = 0.07). Against plain
  notes, the record won 17 to 6 (p = 0.03) and the file 20 to 10 (p = 0.10).
- **An open remark** is a sentence on the same subject that waits for a person, on a list that we call **the desk**. It shows in the file, but under the answer there is at most a count: a tuner who reads only the answer may miss it.
- **The two people at the desk are code.** One has the answer key, the other files every remark unread.

### Where the file lost

| Right, by kind of question | Today, 24 | The past, 16 | Something else, 8 | Nobody told us, 16 |
|---|---|---|---|---|
| Small model: record | 20 | 10 | 7 | 10 |
| Small model: file | 16 | 10 | 7 | 13 |
| Haiku: record | 24 | 16 | 6 | 16 |
| Haiku: file | 20 | 11 | 8 | 16 |

A model writes the file, and what it misreads stays wrong. The customers had told us 40 things that count today. In the small model's file 27 were right (Haiku: 32). The rest:

- **Lost changes: 5 (Haiku: 2).** "Friday suits me from now on" never became the customer's day. Another 6 (Haiku: 4) are there only as a remark.
- **Endings by mistake: 2 (Haiku: 2).** Both models filed "The gate has been scrapped" as the place to park, and that ended the right one.
- **Inventions: 2 (Haiku: 1).** On subjects that nobody had told, the file had "Our harvest supper is on the 26th" as a customer's days.
- **The past.** The file shows one earlier fact per subject, the record all of them. 5 of the 9 questions that Haiku got right only from the record are about the past.

### What the file does buy

- **A shorter prompt:** a little over half the tokens per question. The file also has an upper limit, however much the customer writes (`theFileHasAFixedSizeHoweverLongTheRecord`). The record grows with every message.
- **Fewer wrong answers without a warning, on the small model:** 3 against 13, or 9 against 13 if you count those with an open remark. On Haiku the record had none.
- **The state of things at a glance:** what holds, since when, in whose words, and what isn't known.
- **A person can correct it.** One click takes back a wrong fact, with everything that it had ended (`aWrongEndingIsShownToAPersonAndTakenBackWhole`).
- **Forgetting by subject.** A record can forget too: delete the lines. The file adds two things. It finds the sentences on a subject, and afterwards the database refuses to file an older one under it
  (`aForgottenSubjectHasNoWayBack`).

**Reading isn't free.** The model has to read every message first, which the record doesn't need:

| Per customer, about 11 messages | `qwen3.5:4b` | Claude Haiku 5.5 |
|---|---|---|
| Reading them once, with one tidy-up | 66 calls, 94 s, $0.0025 | 62 calls, 60 s, $0.0053 |
| Each question is then cheaper by | $0.00007 and 3.3 s | $0.00012 and 0.1 s |
| The money is back after | 35 questions | 46 questions |

A tuner with a few visits a year never asks that many: here the file doesn't pay for itself.

### Which one to use

**The dated record in one prompt:** if the messages fit. Start here. `WholeRecord` has the rules that tell the model how to read dates.

**A file like this one, when at least one of these is true:**

- people have to check and correct what the assistant believes, and somebody will really read the list of remarks;
- a customer can ask you to forget one subject and keep the rest;
- the record no longer fits, or you ask about one customer dozens of times (we tested neither).

**Never:** plain notes without dates, the worst row. We didn't test notes with a date on each.

## Five episodes

| Episode | The failure you see | What fixes it | Steps, with seconds | Code on screen | Take away |
|---|---|---|---|---|---|
| 1. **My AI assistant remembers things that are no longer true** | "You need to ring Ada's bell twice, but since she is away this week, you must call 0555 0142 for access." | Every fact has a first day and a house. The code: 4417 | `plain` 16, `read vera` 49, `file vera` 0, `ask vera` 7 | `PlainNotes.remember`, `V2__file.sql` (`fact`, `place`, `period`), `CustomerFile.lines` | Write down when a thing began, and let its end follow from the next one |
| 2. **A new message isn't always a correction** | "Mornings are fine", in September, after a summer's exception | The model describes the sentence, and code keeps the exception as a remark: "Evenings after six are best" | `latest` 15, `read mina` 37, `exception` 2 | `LatestWins.write`, `JudgeStep.prompt`, `Effect.ofTheSentence` | Let the model describe a sentence, and let code decide what it changes |
| 3. **Why not put the whole history in the prompt?** | "Rosa wants the piano tuned to 442." That is her cousin | The file has a line for the pitch, and it says "not known" | `record` 6, `read rosa` 42, `ask rosa` 2, `sizes` 0 | `WholeRecord.RULES`, `CustomerFile.lines`, `AnswerStep.answer` | Try the whole record first, and test it on things that nobody told: a small model may fill the gap from somebody else's line |
| 4. **An agent that tidies its own memory** | The tidied notes say "Only Tuesdays". Since April it's Saturdays | The file still says "Saturdays": its tidy-up may only point at sentences, and a person files them | `self-tidy` 21, `read hugh` 37, `tidy` 24, `desk` 0, `settle` 3 | `PlainNotes.tidy`, `TidyUp.point`, `V3__logins.sql`, `Desk.settle` | What runs while nobody looks may point at a sentence, but not write one |
| 5. **"Delete that": does your agent really forget?** | The deleted gate code is back once the notes are made again | The only copy is deleted, and the subject is sealed. Reading again and the old mail bring nothing back | `read hugh` 39, `forget-note` 26, `forget` 2, `again` 1, `kept` 0 | `V2__file.sql` (`subject`, `said_after_the_forget`), `Forgetting.PREVIEW`, `Forgetting.confirm` | You can only forget what you keep in one place |

Dunmallow Pianos and its customers are invented, and chosen **because** these failures happen with them. The table above says how often each version is right.

**Episode 3 shows a failure of the small model.** Asked for a phone number that the customer never gave, it said "Ring 5." from the record. Haiku made no such mistake. And the record gets episode 1 right, as the demo shows.

**In episode 4,** the small model says Tuesdays even before the tidy-up, when "Available only on Saturdays" still stood in its notes. What the pass takes away is the right line. It is gone, or called out of date.

## Run it

You need macOS or Linux, Docker, a JDK (17 or newer; Gradle fetches Java 25 itself), `jq` and [Ollama](https://ollama.com). On a Mac:

```bash
brew install ollama jq
ollama serve                 # in a terminal of its own, unless Ollama is running already
ollama pull qwen3.5:4b       # once, 3 to 4 GB
```

Then, from the root of the repository:

```bash
core-concepts/memory/demo.sh                                              # everything, 5 to 6 minutes
core-concepts/memory/demo.sh up plain read vera file vera ask vera        # episode 1
core-concepts/memory/demo.sh up latest read mina exception                # episode 2
core-concepts/memory/demo.sh up record read rosa ask rosa sizes           # episode 3
core-concepts/memory/demo.sh up self-tidy read hugh tidy desk settle      # episode 4
core-concepts/memory/demo.sh up read hugh forget-note forget again kept   # episode 5
core-concepts/memory/demo.sh down                                         # stops the app and its Postgres
```

`up` takes 10 seconds, and longer the first time. It starts Postgres on 127.0.0.1:25443 and the app on 127.0.0.1:8122, with nothing read. They run until `down`.
A model doesn't always say the same: each step tells you if its failure didn't show.

Your own question, once `read vera` has run:

```bash
curl -s 127.0.0.1:8122/customers/vera/questions -H 'content-type: application/json' \
  -d '{"question": "What pitch does she want now?"}' | jq -r .text
```

[`demo.http`](demo.http) has every request, also the clicks. To start with an empty database: `docker compose -f core-concepts/memory/compose.yaml down -v`.

## Component map

```mermaid
flowchart TD
  M[Message] --> S[(1 Message log<br/>the only words)]
  S --> C[2 Copy step: model<br/>which sentence tells what?]
  C --> J[3 Judge step: model<br/>whose, when, same or different?]
  J --> E{Effect<br/>code}
  E -->|a change| W[4 Fact writer] --> F[(5 Customer file<br/>pointers with a first day)]
  E -->|in doubt| R[(Remarks)]
  T[8 Tidy-up: model] -->|may only point| R
  R & F -->|remarks, endings| P[Person at the desk] -->|settles, strikes| W
  Q[Tuner's question] --> A[7 Answer step: model]
  F -->|always, limited size| A
  S -->|6 Lookup| A
  A --> O[Answer, with sentence and date]
  X[9 Forgetting] -->|deletes, seals| S & F
  G[0 Gateway: budget, step limit, trace] --- C & J & T & A
```

| # | Component | Why it exists |
|---|---|---|
| 0 | `ModelGateway`, `Run` | Every model call is reserved, paid for and traced |
| 1 | `MessageLog` | The one place with the customer's words, sentence by sentence |
| 2 | `CopyStep` | Finds the sentence that tells one of seven subjects: address, access, parking, contact, times, piano, pitch |
| 3 | `JudgeStep`, `Effect` | The model describes the sentence, and code decides what it does to the file |
| 4 | `FactWriter` | Files a whole message, or nothing of it |
| 5 | `CustomerFile`, view `period` | What holds on a day, what no longer does, and what isn't known |
| 6 | `Lookup` | Finds other sentences by their words, for what has no line in the file |
| 7 | `AnswerStep` | Answers, with sentence and date |
| 8 | `TidyUp`, `Desk` | A second look at what was missed, and where a person decides |
| 9 | `Forgetting` | Deletes sentences, and seals the subject |

## Guarantees

| Guarantee | What makes it hold | Test |
|---|---|---|
| Only the customer's own sentences are filed, never the model's words | Facts and remarks hold the number of a sentence, by foreign key. A copy that is too unlike every sentence of the message files nothing | `aFactEndsWhereTheNextOneBegins`, `aFactNeedsASentenceAndItsPlace` |
| On any day a subject has at most one current fact | No end is stored. The view `period` works it out: the earliest start among the facts learned later on that subject | `theViewAgreesWithAnOracleThatDecidesDayByDay` |
| A key is current only while the piano is at its house | Each house has a number, and a key carries it. So Ada's line ends on 1 October, though nobody wrote a word about her key. While a move is announced, a person says which house | `aKeyIsCurrentOnlyAtTheHouseItOpens` |
| Code decides what a sentence changes | The model says whose situation it is, how long it holds, and whether it differs. Only "this customer, for good, different" ends a fact. "Just this summer" becomes a remark | `onlyADifferentSentenceForGoodChangesTheFile` |
| Every ending is listed until seen, and one click undoes all of it | Nothing was written where the old fact ended, so without the wrong one it is current again | `aWrongEndingIsShownToAPersonAndTakenBackWhole` |
| The tidy-up can't change an answer | Its Postgres login can only add a remark that the answer step never sees. The assistant's can only read. (The migrations and `POST /reset` use a superuser) | `theTidyUpCanPointButNotWrite`, `nobodyMayMoreThanTheirWorkNeeds` |
| After a forget, nothing on that subject can rest on a sentence from before the click | The seal: the number of the customer's newest sentence, and a check that refuses it and all lower ones. A wrong date can't get around a number. An older mail that comes in later isn't stored | `aForgottenSubjectHasNoWayBack` |
| A click deletes only what the person was shown | It carries a hash of the lists | `aClickAfterAnyChangeIsRefused` |
| An answer is shown only with a sentence that was in its prompt. Whether it *follows* from it, the tuner has to read | Code drops every other number, and takes the sentence from the database | `anAnswerNamesTheSentenceItRestsOn` |
| Each message is filed once, and one that can't be read doesn't stop the next | One lock per customer. The model is asked before, and if the file has changed since, the result is only a remark | `twoReadersOfOneMessageFileItOnce`, `aMessageThatNobodyCanReadDoesNotStopTheNext` |
| No customer's words in a log, a trace or a database error | They are recorded without their text, and Postgres leaves rows out of its errors | `aCustomersWordStaysInTheDatabase` |
| No model call that could break the run's budget, by estimate, or its step limit | The most that a call can cost is reserved first. If the estimate was too low, the run ends over its budget by the difference, and nothing more is sent | `aCallIsSentOnlyWhenItsWorstCaseFitsTheRun` |

## Reading map

| Class | What to look for |
|---|---|
| [`PlainNotes`](src/main/java/com/agenticsystemdesign/memory/naive/PlainNotes.java), [`LatestWins`](src/main/java/com/agenticsystemdesign/memory/naive/LatestWins.java) | Without the fix: no dates, and then dates without judgement |
| [`WholeRecord`](src/main/java/com/agenticsystemdesign/memory/rival/WholeRecord.java) | The rival. Copy its rules if you choose the prompt |
| [`V1__log.sql`](src/main/resources/db/migration/V1__log.sql), [`V2__file.sql`](src/main/resources/db/migration/V2__file.sql) | `fact` has a first day and no last one. The view `period` works the end out |
| [`CopyStep`](src/main/java/com/agenticsystemdesign/memory/read/CopyStep.java) | `nearest`: a sentence of the message comes out, or nothing |
| [`JudgeStep`](src/main/java/com/agenticsystemdesign/memory/read/JudgeStep.java) | Three narrow questions. A date is on offer only if code found one |
| [`Effect`](src/main/java/com/agenticsystemdesign/memory/read/Effect.java) | The rules, in plain Java: the first that fits counts |
| [`FactWriter`](src/main/java/com/agenticsystemdesign/memory/file/FactWriter.java) | It only adds. No line in it ends anything |
| [`CustomerFile`](src/main/java/com/agenticsystemdesign/memory/file/CustomerFile.java) | `lines`: at most four per subject, and "not known" |
| [`Lookup`](src/main/java/com/agenticsystemdesign/memory/answer/Lookup.java), [`AnswerStep`](src/main/java/com/agenticsystemdesign/memory/answer/AnswerStep.java) | What stays out of the prompt, and which answers aren't shown |
| [`TidyUp`](src/main/java/com/agenticsystemdesign/memory/tidy/TidyUp.java), [`V3__logins.sql`](src/main/resources/db/migration/V3__logins.sql) | The pass has a login that can't write a fact |
| [`Desk`](src/main/java/com/agenticsystemdesign/memory/tidy/Desk.java) | Settle, strike, "same place" |
| [`Forgetting`](src/main/java/com/agenticsystemdesign/memory/forget/Forgetting.java) | Three lists before the click, one transaction after it |

Plumbing: `gateway/` and `run/` (model calls and their limits), `web/`, `Logins`, [`customers.yaml`](src/main/resources/customers.yaml). Main code is 3,700 lines of Java and 120 of SQL.

## Failure modes

| What goes wrong | What happens | Where to see it |
|---|---|---|
| A new piano is read as a new address | The address ends, and with it key and parking space. The desk lists that, and "strike" brings them back | `read mina`, then `POST /facts/{id}/strike` |
| "It's 13 and not 31" is read as a move | The key is "not known" until a person clicks "same place" | `theSamePlaceUnderACorrectedNumberKeepsItsKey` |
| The tidy-up points at nonsense | "Moths, do you think?" waits at the desk, as a remark on the pitch. The file is unchanged | `tidy` |
| The model is away | The message stays unread, and the file says so. The next reading carries on | `withTheModelAwayAMessageStaysUnreadAndIsReadLater` |
| A reply can't be read | An error, and never "The file doesn't say" | `aReplyThatNobodyCanReadIsAFailureAndNotAnAnswer` |
| A message imitates a line of the file | Without its quotes and brackets it is an ordinary sentence. What it claims is still believed | `noSentenceCanPoseAsALineOfTheFile` |

## Laptop vs production

| Concern | Here | Production |
|---|---|---|
| Who may ask, and who wrote | Anybody on this laptop; whoever posts is believed | Sign-in, access per customer ([`rag`](../rag), [`support-agent`](../../problem-breakdowns/support-agent)) |
| The desk | JSON endpoints | A page that somebody is responsible for reading |
| Deleted sentences | Gone from every query. Old row versions stay on disk until `VACUUM`, and a prompt may still be in the model server's cache | Also backups that expire, and forgets run again after a restore |

## Tests

```bash
./gradlew :core-concepts:memory:test            # the lesson: a scripted model, and a real Postgres in Docker
./gradlew :core-concepts:memory:hardeningTest   # races, rights, refusals, random histories, the exam's grader
```

18 tests are the lesson: start with [`MemoryTest`](src/test/java/com/agenticsystemdesign/memory/MemoryTest.java) and [`EffectTest`](src/test/java/com/agenticsystemdesign/memory/read/EffectTest.java). 164 more cover the edges. Two of
them play 300 random histories each: `theViewAgreesWithAnOracleThatDecidesDayByDay` and `withNobodyAtTheDeskAWrongKeyNeedsAMoveThatWasCalledOffOrPutOff`.

### Print the tables, or sit the exam again

These two print the tables above from the saved answers, and list every mistake. They need Docker, but no model, and any word will do as the key:

```bash
./gradlew :core-concepts:memory:liveTest --tests '*heldOut*' -i | grep LIVE
MEMORY_EXAM=haiku ANTHROPIC_API_KEY=none ./gradlew :core-concepts:memory:liveTest --tests '*heldOut*' -i | grep LIVE
```

The questions and their keys are in [`held-out.yaml`](src/test/resources/held-out.yaml), and the answers and verdicts in [`exam/`](exam).

**To sit it again,** move `exam/held-out-local.jsonl` or `exam/held-out-haiku.jsonl` away. Run the same command with Ollama (about half an hour), or with a real key (about ten minutes; ours cost $0.066, and it stops at $0.50). A new
answer is added to `exam/held-out-verdicts.yaml` without the name of its version, and the test fails until somebody has put RIGHT, WRONG or NO_ANSWER there. Then run the command once more.

**What that shows:** whether the same models give the same answers to the same questions. They may not, even at temperature 0. **What it doesn't show:** how the versions do on unseen customers. These are public now: a prompt changed with
them in view needs new ones. [`sample.yaml`](src/test/resources/sample.yaml) explains the format.

## Limits

1. **A change can be lost, and nothing says so.** In our demo run Rosa's "Tuesdays or Wednesdays are good for me" never reached her file. Under her days stood a sentence about scaffolding.
2. **A question that takes something for granted can get the old answer.** Asked "Who has the key?" at Vera's, the file said "The customer's key is held by Ada at number 9", with the sentence about the door code under it. In the exam it offered a
   phone number, above the sentence that says the number is dead.
3. **A move that is called off needs a person.** Until somebody strikes it, the file names the new address from the announced day on. The exam has no such case.
4. **A careless person at the desk can do harm.** In our one run the file had 20 of the 40 things right afterwards, against 27 with nobody there. In answers it was 43 against 46, which shows nothing.
5. **What stays after a forget can still tell.** "Funny, I still type 2290" stays if a person lets it. And unless told otherwise, the click also deletes "The floors look splendid", which no subject has on file.
6. **After a forgotten move,** a key for the new house is filed at the old one, and is current there.
7. **One fact per subject.** Two pianos need two customers. A second announced move waits at the desk. On an empty subject, a short exception becomes the fact.
8. **Dates** like "October the 1st" aren't recognised; "1 October", "October 1st" and "the 1st of October" are.
9. **The tidy-up** looks at the newest 40 loose sentences. If they yield nothing, it never gets to older ones. And it skips a sentence from the same day as the current fact, even if it was said later.
10. **Two sentences on one subject in one message:** only one is filed under it. The other leaves no remark on it, and the tidy-up may skip it (9). We found this, and the same-day rule in 9, after the exam, and left the code alone, so that the numbers above are its own.
11. **The exam is small:** eight invented customers, a year of messages each, one run, no human judge. We haven't measured a record of several years.

## Built in more depth elsewhere

- [`personal-assistant`](../../problem-breakdowns/personal-assistant): memory in a whole assistant, with a database per user.
- [`context-engineering`](../context-engineering): what to load, what to look up, and what to shorten.
- [`rag`](../rag): search, and access rights inside the query.
- [`evals`](../evals): judges, and how far to trust them.

## Further reading

- Anthropic, [The components of agent memory](https://www.anthropic.com/research/components-of-agent-memory): a small part always loaded, a searched log, and an offline tidy-up.
- Wu et al., [LongMemEval](https://arxiv.org/abs/2410.10813): a benchmark with updates, time and unanswerable questions. Facts *instead of* the original text lowered scores, so we keep the sentence.
- Rasmussen et al., [Zep](https://arxiv.org/abs/2501.13956): a contradicting fact closes the old one, and facts lead back to their message.
- Packer et al., [MemGPT](https://arxiv.org/abs/2310.08560): a fixed part in the prompt, the rest searched, and the model writes its own memory.
- PostgreSQL 18, [CREATE TABLE](https://www.postgresql.org/docs/18/sql-createtable.html) (`ON DELETE SET NULL (column)`),
  [vacuuming](https://www.postgresql.org/docs/18/routine-vacuuming.html), [logging](https://www.postgresql.org/docs/18/runtime-config-logging.html).
