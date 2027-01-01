# The probe: what is where, and the marks

Everything in here is invented: towns, firms, papers, studies. Nothing says anything about real street lights.

| File | |
|---|---|
| `pages/`, `keys.json` | The first web, 43 pages, and who found out what (shown to nobody). `names.md`: every name, looked up |
| `web.py`, `ask.py`, `ask_haiku.py`, `haiku.sh`, `loop.sh` | Search; one request to the 4B or to Haiku; the paid runs with their ledger; pieces of at most three minutes under the machine's lock |
| `reader.py`, `number.py`, `paid.py` | The reader's prompts and forms, and its keys; how code reads a percentage; who paid |
| `versions.py`, `agent.py`, `alone.py`, `planner.py`, `film.sh` | The versions on single questions; the agent's loop; the whole question without a list; who thinks of the questions; a filmed case alone on a fresh server |
| `Sources.java`, `cases.py`, `webs.py`, `breaks.py` | The core rule, its cases on paper, random webs with a judge that knows who planted what, and what the checks notice |
| `schema.sql`, `schema_try.py` | The ledger on a real Postgres, and what it refuses |
| `tab.py`, `ablate.py`, `report.py` | Tables from the saved replies (`raw/table.txt`, `raw/ablate-4b.txt`), and the report on one question as code prints it |
| `author-sheet.md`, `check_web.py`, `check_web_try.py` | For the authors of the exam's webs, and a right web and twenty wrong ones for the checker |
| `freeze.py`, `frozen/` | Every prompt with its form, as the code sends it, and the hash that the plan names |
| `raw/` | Every reply. `form1`, `form2`, `form3`, `plan1`, `no-paid`: runs of forms that were changed; a reply counts only if it stands in a file directly in `raw/`. `raw/haiku/spent.txt`: the ledger over all starts |

Start: `javac -d classes Sources.java`, then `python3 tab.py raw/r1-4b.jsonl`.

# Marks, each written before its run

Model `qwen3.5:4b` (Ollama 0.40.26, M1 Pro, temperature 0, thinking off) unless it says Haiku. 2027-01-01.

## Round 1, written before it was asked

**The reader** on every page that answers a question, and on pages beside it (`reader.py`). Marks: the answer right, or left open where the sentence has several numbers, in at least 90 of 100; answer, finder and seller all right in at least 80 of 100.
**Who paid** (`paid.py`, ten small pages): at least 8 of 10, and no payer named on a page of the first web that names none.
**Single questions** (`versions.py`, 11 questions in two wordings): the module silently wrong in at most 1 of 22 and right in at least 12; at most one in five of the sources that it counts stands there with an answer that its page doesn't give. The rivals' numbers are written down as they come: the careful agent; one prompt with the same pages that the module's two searches bring, with the module's own rule in it; the same with a row for each page first.
**Three things are decided by what comes out of this run, from the saved readings:** whether only pages that hold one of the question's words should be read; five results a search or ten; and whether "how it was found out" has to hold a number or a "we". Each stays out unless a silent mistake comes back without it.

### The reader, as it came out (`raw/reader1-4b.jsonl`)

47 of 53 right and 2 left open (marks met); answer, finder and seller right in 46 of 53. No page that names no payer got one. Wrong: the Test Desk's second number (70) for its first (49); the police's correction "nothing"; Tussockby's 96 doors read the wrong way round, and the university's moths; no sentence for how Eskerby counted its repairs. "For half a year 41 lamps ... 72 percent" had been left open because of "half": now a fraction is only read in a sentence without a percentage, and "half a year" is none (`number.py`; no prompt changed).

### Round 2 of the reader's first question, written before it was asked

`paid.py` showed what the keys had nearly hidden: who paid, 8 of 10 (mark met); but of its four pages that found **no** difference three were read as "nothing" or as a yes, like the police's correction. Whoever looked and found no change has found something out. The first prompt says that now, in one sentence. It is the second and last round for this prompt. Marks: the four "no" pages of `paid.py` right in at least 3 of 4, the keys not below 47 + 2 of 53, and "nothing" still said for the pages that answer nothing (at most one wrong). If not, the first form stays. The module's run on single questions was stopped after its first two rows for this and begins anew (`raw/form1/`).

**As it came out** (`raw/reader-4b.jsonl`, `raw/paid-4b.jsonl`): marks met. Three of the four "no" pages right, 9 of its 10 answers, who paid 8 of 10; on the keys 48 of 53 right and 1 left open, answer, finder and seller right in 46. The correction and the university's moths are read now; the stargazers' letters are read the wrong way round instead, and one page beside the question got an answer. The form stays.

**What the new sentence broke, and the words.** In the run that followed (`raw/form2/`, stopped after five rows) the module was silently wrong twice: pages about *complaints* were read as "no" to the question about *offences*. None of them holds the word offence, crime, theft or burglar. By the rule written above ("each stays out unless a silent mistake comes back without it") the question's words are back: they come with the question, a page without any of them isn't read, and the report says how many that were. One prompt gets the same pages; the careful agent is told the words. The proposer suggests words, too. All runs begin anew, Haiku's as well. Marks as before.

**An older page with the same words.** In Haiku's first run (`raw/form1/r1-haiku.jsonl`) the Gazette's "it is what we measured" counted as a source in 2 of 11, because neither search had brought the seller's page. The answer was right all the same. The first plan followed every answer back, round after round. Here it is one search for each finding, and only an older page that holds its words or its number is read. Mark: no page that repeats is counted in those two cases, and it costs at most two more pages a question.

## Who thinks of the questions, written before it was asked (`planner.py`)

One call, no page. Five decisions: street lights, 20 miles an hour, bins every two weeks, a library without staff, artificial turf. The clerk's four subjects for each were written down first (in the file). Mark for "the proposals are good" on a model: at least 3 of the 4 subjects in at least 4 of 5 towns, and at most one question in eight that our form can't take. **What we expect on the 4B:** it misses that, crime among the first. Then the sentence is "a model proposes, and you have to add".

## The films, written before they were asked

Each wording alone on a fresh model server, four wordings.
- **Episode 1, S2, October:** `careful` silently wrong in at least 3 of 4, the module right in at least 3 and silently wrong in none.
- **Episode 2, C3, October:** everything in one prompt (`prompt`) silently wrong in at least 3 of 4, although the correction is among its pages; the module silently wrong in none, and its report names the police's finding as taken back, with the sentence, in at least 3 of 4.
- **Episode 3, the whole question without a list** (`alone.py`): in at least 3 of 4 at least one of the clerk's four subjects has no search, and the report doesn't say so. Beside it the strongest simple cure, `told` (writes its own questions, searches twice, has to end with what it didn't look for), and `list` (the clerk's list). They are reported as they come: if `told` covers all four and says what is missing in 4 of 4, a prompt is enough, and the episode goes.

## Haiku 5.5, written before it was asked

The 11 questions in their first wording for the module, the careful agent and one prompt; the five plans; the whole question alone and told, three and two wordings; episode 2's question in one prompt, four wordings. At most $0.20 for all of it, $0.43 with what was spent before this round ($0.230254). No mark for who wins: if one of the others is within two of the module, the first screen says "with a strong model, start with one careful agent". Episode 3's failure is real on Haiku if at least one subject has no search in 3 of 3 and the report is silent.

## A mistake of ours in the rival's tool, found in its first replies

The careful agent's first runs on the 4B were poor for a reason of ours: it asked for page "\nS1", and `open_page` answered that there is no such page (brackets and spaces were taken off, a line break wasn't). Haiku never writes that. The tool now takes the first S and number that it finds; the careful agent's runs begin anew (`raw/form2/careful-4b-tool-bug.jsonl` has the old ones, and isn't counted).

## More about the films, written after the table's runs on the 4B and before any film

In the table the one prompt gets only the pages that hold the question's words (4 to 13 of them), and that helps it: on the crime question of October it was right once and too careful once. The review's failing side had every page of the day in the prompt. So there is a fifth version for the film, `all`: every page that was there on that day, the same words, the module's rule included.
- **Episode 2:** `all` silently wrong in at least 3 of 4. `prompt` and the careful agent are filmed beside it as the strongest simple versions, and told as they come. If `all` misses the mark, and no other version meets it, the episode goes.
- **Episode 1:** if the careful agent misses its mark, the one prompt takes its place if it meets the same one (in the table it was silently wrong in both wordings, with 3 and 4 sources).

## Who thinks of the questions, as it came out, and round 2 (written before it was asked)

`raw/plan1/`: Haiku thought of at least 3 of the clerk's 4 subjects in 5 of 5 towns, and 2 of its 39 questions don't fit our form (mark met). The 4B thought of 2, 4, 2, 1 and 4: **mark missed.** No crime, no glare, no rats. It also began nearly every question with "By how many percent", copied from the prompt's example, until none of them meant anything, and its words were units ("kWh", "lamp").
Round 2, the last one: six headings that hold for anything that a town does, one question under each, asked as "Do ...?"; no example for a number before the one for yes or no. The headings were written by us after the first lists were read, so these five towns say how well a checklist is filled in, not how well a model thinks of it. Marks for both models as before.

## A change of the grader, made after the table's results were known

Where nobody has found anything out, the careful agent twice answered "not known" and gave 1 source. That was graded as silently wrong. But "not known" misleads nobody, so it is "too careful" now. It takes two silent mistakes from the agent with ten results (no rival any more), one each from the plain agent and from one prompt with rows, and none from the module. It wasn't decided blind. The exam grades like this.

## The films, as they came out (4B; `raw/film1-4b.jsonl`, `raw/film2-4b.jsonl`, `raw/film3-4b.jsonl`)

- **Episode 1:** the careful agent silently wrong in 4 of 4 (72 with 1, 2, 2 and 3 sources), the module right in 4 of 4. Mark met. In the table's run, after other questions, the same first wording had been right: the filmed step runs alone.
- **Episode 2:** every page in one prompt silently wrong in 3 of 4; the module right in 3 and in the fourth "taken back", with the police's sentence, and never silently wrong. Mark met. In that fourth wording the reader found nothing on the correction's page, and the question at the police's own house did its work: without it the module would have said YES with one source. The one prompt with only the pages that hold the question's words: once silently wrong, once right, twice too careful.
- **Episode 3:** left alone, in 3 of 4 wordings at least one of the clerk's subjects has no search and the report doesn't say so: crime and the colour of the light, the colour, crime. In the fourth, one search brought pages on all four subjects, and they are in the report. Mark met. Haiku never searched for crime in 4 of 4, and all four of its reports have it all the same, from pages that other searches had brought. **On Haiku the failure isn't real on this web.**

**A limit of ours, set while episode 3 ran:** told to write its own questions first, the 4B once searched 54 times, 25 of them for how long the lights last, until one reply took two minutes: 421 seconds in all (it is in the file). From the next run on, an agent is also stopped when its conversation is longer than 20,000 tokens, and that is written down as our limit.

## Is the rival as strong as it can be? Written before it was asked

The careful agent is right in only 3 of 22: after one search it opens one to three pages. A list of ten results may be too long for the small model. So it is asked once more with five results a search (`careful5`), in the table and not in the films. If it has fewer silent mistakes, or as many and more right, it is the rival of the table and of the exam.

**As it came out:** with five results the careful agent is right in 10 of 22 and silently wrong in 5 (ten results: 3 and 7). It is the rival of the table and of the exam. On Haiku both have 9 right of 11 and no silent mistake. In episode 1's four wordings, five results: silently wrong in 2 ("3" and "4" sources), in the others "not known" and "they disagree". So the episode says both.
**The one prompt with a row for each page first** does better than without (`rows`, `prompt`), so it is rival 2. It is filmed on the questions of episodes 1 and 2, too, and asked on Haiku. Marks: none; told as it comes.

## The table, as it came out (`raw/r1-4b.jsonl`, `raw/r1-haiku.jsonl`, printed in `raw/table.txt`)

- **4B, of 22:** the module 15 right, 1 silently wrong, 4 times "they disagree" where they don't, 2 too careful. Marks met. Of its 42 counted sources 9 stand beside an answer that the page doesn't give: 21 in 100, **mark missed by one source.**
- The careful agent with five results 10, 5, 3, 4; one prompt with rows 12, 4, 2, 4; one prompt 10, 4, 4, 4; the careful agent with ten results 3, 7, 2, 10; plain 3, 12, 0, 7. "Not known" to everything would have 6 right.
- **Haiku, of 11:** the module 10 and 0 silently wrong, the careful agent 9 and 0, one prompt with rows 8 and 1, one prompt 7 and 2. None of the module's 16 sources is misread. The agent is within two of the module.
- **The older page with the same words:** brought 4 pages in the 4B's 22 questions and 6 in Haiku's 11. Without the seller's page the Gazette had counted in 2 of Haiku's 11 (`raw/form1/`); now in none. Mark met, but for its price: three more pages on one question instead of two.
- **What stays out:** a number or a "we" in the sentence that tells how (no silent mistake comes back without it, and it would cost two right answers). **Ten results stay:** with five, one silent mistake comes back (`raw/ablate-4b.txt`).
- **The proposer's second round:** Haiku 4, 4, 4, 3, 4 of the clerk's subjects, mark met; the 4B 2, 3, 1, 2, 4, **mark missed again.** The second form stays, because its questions can be used.

Haiku in this round: $0.110250; in all $0.340504.

# The final form, after two reviews that approved the plan with replacements

## What changed in the requests, and what is asked again (written before it was asked)

Nothing was asked before this was written; what follows was worked out from the saved replies (`tab.py`), without a model.

- **The reader's second question no longer asks who paid** (review, cut 1: no episode, no count and no outcome used it). `raw/form3/` has the replies to the old form.
- **A heading of one word keeps its full stop** ("Summary." was shown as "Summary:"). The ledger refuses a sentence that isn't on the page letter for letter.
- **`p33` says what it was meant to say.** It asked "would you keep the light?", and the question is about complaints. Now it asks "does the new light bother you at home?" and the two counts are turned round (40 of 47 for keeping: 7 of 47 bothered). This is a mistake of ours in the page, and the change helps the module more than the rivals: of its 9 misread sources 4 were this page.
- **The search tool of the agent with five results says "the five best pages".** It said ten. So all runs of this rival are made again.
- **Which older pages are read** before a finding counts is now decided by `Sources.couldHaveSaidIt`, the same words and numbers as in the rule (the question's own numbers and the answer aren't telling there either).

Asked again on the 4B: the reader's keys; the module's 22 questions and its films (4 and 4); the careful agent's 22 and its films (4 and 4); of the one prompt (with and without rows) only the requests that hold `p33` (two questions in two wordings) and the fourth wording of film 1, whose pages come in another order now. All other saved replies answer exactly the request that is frozen, and count. Haiku isn't asked: its module row was made with the old second question, its rows on warm light with the old `p33`, its careful agent with "ten" in the tool.

**Marks.** *The reader:* right or left open in at least 47 of 53, and answer, finder and seller right in at least 45 (46 with the old form). *The module, 22 questions:* silently wrong in at most 1, right in at least 12, at most one in five of its counted sources misread. *Film 1:* the module right in 4 of 4; one prompt with rows silently wrong in at least 3 of 4. *Film 2:* the careful agent silently wrong in at least 3 of 4; the module never, and in each wording its report says NO with the police's page of August or `TAKEN BACK`; the filmed third wording says `TAKEN BACK`. If the reader's mark or the module's is missed, "who paid" goes back in and is asked as before. If film 2's third wording comes out in another way, the episode is filmed on a wording that shows the failure and the fix, or the plan says that none does.

## The rows of one prompt, added up by code (no model; written after the replies were known)

`versions.added`: the saved rows go to the module's own `Sources`. A row has no sentence that tells how, so code can compare only the two pages' words; everything else is the module's rule. The review's sketch, written after its author had seen the replies, left out the words too and had 14 right and 6 silently wrong on the 4B, 9 and 1 on Haiku. With them: 14 and 5 on the 4B, **10 and 0 on Haiku, as many as the module.** We chose the words because the rule has them, not by the result; both are written here.

## The grader, changed once more with the results known

Where only copies agree, "they disagree" with 0 sources had counted as right. It is false, so it goes into its column now; so does "they disagree" where nobody has found anything. And with 0 sources the answer may be one that a page gives, or "not known", and nothing else. On the saved replies this moves one: the careful agent's fourth wording of film 1. (The change before this one, "not known with 1 source beside it is too careful", took two silent mistakes from the agent with ten results, which is no rival any more, one from the plain agent, one from one prompt with rows, and none from the module.)

### Stopped after 13 rows, and the deciding run put first

Without "who paid" the reader says `NOT_SAID` about the police's "For equal periods there is no fall", where it had said `THIS_PAGE`; in the table's run two right answers became "too careful". My marks above would have let that pass. **The review's own condition is stricter: "the module right as now. If that is missed, it stays."** It holds. So film 2's four wordings for the module are asked first (`raw/film2-nopaid.jsonl`). Right now: 3 right, 1 `TAKEN BACK`. With fewer than 3 right the question about who paid goes back into the form, and everything of the module is asked again with it.

**As it came out** (`raw/no-paid/`): the reader 49 of 53 right and 1 left open, answer, finder and seller right in 46: met. **Film 2: 0 of 4 right, where it had been 3.** It says `TAKEN BACK` in all four and never YES, but that the police now say "no" isn't counted any more. **The review's condition is missed, so "who paid" stays in the form.** Why one more question changes the answer to another we can't say; the form is frozen as it was measured. What the cut would have saved is a column and a line in the report; the line says "about who paid", as the attack wanted.

With it, a saved reply of the module counts where all its requests are the same as now: 8 of the 22, film 2's four, and film 1's first. The other 14 and 3 are asked again, and the reader's keys on the five pages whose text or heading changed (`p09`, `p25`, `p32`, `p33`, `p42`). Marks: as above, the module's 22: silently wrong in at most 1, right in at least 12, at most one in five misread.

## The rival's tool, put back (written before its last requests were asked)

With "the five best pages" in its tool, which is true, the careful agent was right in 7 of 22 and silently wrong in 8; with "the ten best pages", which isn't, in 10 and 5 (`raw/five-said/`). It is one word, and at this size it may be chance. But a correction of ours may not weaken the rival: as before, **the form with fewer silent mistakes is the rival, and that is the one that says "ten".** So its saved replies count again, Haiku's too. Only the two requests that hold `p33` (W3/0 and W1/1) are asked once more. The films are the same in both forms: in film 1 silently wrong in 2 of 4, in film 2 in 4 of 4. The tool keeps its sentence, and the plan says that it isn't exact.

## The final numbers, as they came out (2027-01-01; `raw/table.txt`)

- **The reader** (`raw/reader-4b.jsonl`): 48 of 53 right, 1 left open, answer, finder and seller right in 46. Met. `p33` is read the wrong way round with its clearer question, too.
- **The module, 22 questions:** 17 right, 0 silently wrong, 3 false "they disagree", 2 too careful; 7 of 42 counted sources misread. **All three marks met.** Before: 15, 1, 4, 2 and 9 of 42. The two that turned are M1/1 and W1/1; both read a page whose text on the screen changed by a full stop or a question.
- **Film 1:** the module right in 4 of 4; one prompt with rows silently wrong in 3 of 4, and in the fourth, asked again, it says "they disagree" (it had said "not known"). Met. Its rows added up by code: nobody, in 4 of 4.
- **Film 2:** the careful agent silently wrong in 4 of 4; the module NO with one source in three, `TAKEN BACK` in the filmed third, never silently wrong. Met.
- **The careful agent:** the two requests with the mended `p33` came out worse than before (right to "they disagree", right to silently wrong): 8 right, 6 silently wrong, 4, 4. With "five" in its tool 7, 8, 3, 4; with ten results 4, 6, 2, 10. It stays the rival.
- **One prompt with rows:** 12, 4, 2, 4, as before; added up by code 14, 5, 1, 2. Haiku: 8, 1, 0, 2; added up by code 10, 0, 0, 1, as many as the module's.
- **Older pages:** `couldHaveSaidIt` picks the same pages as the probe's own rule had in 39 of 41 saved runs; in two of Haiku's the old one had read one page more, for a number that stood in the question or was the answer.

# After the code reviews (2027-01-01, before any question of the exam was asked)

- **Changed in the code around the prompts:** an older page with a finding's words or number is read although it has none of the question's words (`versions.older_twins`), and an older page that is a finding is followed up, too; "approx.", "No. 7", "J. Hobb" end no sentence (`reader.sentences`); a sentence that ends in a question mark gives no number (`number.py`); "taken back" without a sentence counts as unreadable; of numbers the lowest comes first by value (`Sources.together`). The requests themselves are the frozen ones.
- **What that changes in the saved replies:** of the module's 41 runs one, `M1/1` on the 4B. It reads `p01` to `p04` now. These four requests were made on the same model and added to its line in `raw/r1-4b.jsonl`; each says "nothing". Right before, right now, two sources before and now; the module's row has 14.8 calls instead of 14.6, and 6,761 / 524 tokens instead of 6,669 / 518. The older page with the same words or number: 8 pages in 22 questions instead of 4.
- **Asked again from the beginning,** the same question pointed at another sentence of `p42`, one without the 41, read no older page, and came to the same answer. That run isn't used: a reply stands for a request as long as the request stands.
- **Marks:** none were written, since nothing was to be decided by it. All marks above are still met.
