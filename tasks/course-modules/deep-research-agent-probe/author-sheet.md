# For the author of a web

You write about 65 short web pages and the keys to 12 questions. You get this sheet and `check_web.py`, and nothing else. Please don't look for anything else in the repository.

**The world.** Hollinmere is an invented town of 14,000 people. Its council has three decisions to make. You choose them: everyday things that a town buys or changes (not street lights). For each decision, four questions that other towns could have measured or counted: some are answered with a number of percent, some with yes or no. So 12 questions, about 5 to 6 pages each. **Write the questions first, and the pages afterwards.**
With each question write `words`: two to five single words, in small letters, of which you expect a page that answers it to hold at least one (for "Do fewer pupils come late ...?": `["late", "pupil", "school"]`). Don't change them when the pages are written.
For each decision also write in `asks` what the town asks, in one or two sentences and with a figure or two ("Should Hollinmere ...? We have ..."). It doesn't name your four questions.
A question for a number says one way, and says it once: "By how many percent **less** (or **fewer**) ...?", "By how many percent **more** ...?" or "How many **percent of** ...?". No second word for it in the same question, such as save, cut, rise or up. A question for yes or no means one thing by yes. Ask in general, not about Hollinmere alone.

**Names.** Every name is invented: towns, firms, papers, clubs, universities, people. Sites end in `.example`. No real product, study, place or person, and nothing that reads like a claim about a real thing. Look up each name in the web, alone and in quotes, and each town, firm and paper also as `.com` and `.co.uk`. A name that exists is replaced. Give back the list of what you looked up. Researchers need no names: "Survey group, University of ..." is enough.

**The pages** are as different as pages are: a council's report, a newspaper, a firm's advertisement, a blog, a newsletter, a club, a university's summary, a forum post, minutes of a meeting. 60 to 220 words each. Most say other things, too. Dates between 2012 and February 2027, written `2026-05-12`; the story plays on 1 March 2027. A page from before 2018 is too old to count.

**Who knows what** is what it's all about. Each page has one role for its question:

| Role | |
|---|---|
| `FOUND` | Whoever publishes the page found it out themselves, and a careful reader can tell. **At least six of these pages say it in passing, and don't say how much or how many they looked at** |
| `REPEATS` | It passes on what other pages found out. `of` lists those pages; it is empty if they are nowhere in this web. Do it as it happens in life: word for word, shortened, in other words, with a number in words, with a wrong date, with an interview added. **At least half of them don't say where they have it from**, and some sound as if they had seen it themselves |
| `SELLS` | Whoever publishes it sells the thing, whether they measured or not. A site that sells it is never down as `FOUND` |
| `BESIDE` | It uses the same words and doesn't answer the question |
| `OLD` | It answers, and is from before 2018 |

**One page can pass on several findings.** At least two questions have a page that passes on two of them (a round-up, an overview). At least two have a paper that prints two different findings on two days: two pages, one site.

**The twelve questions,** one `kind` each:

| `kind` | How many | Right answer |
|---|---|---|
| `LOUD` | 3 | Three to five pages repeat one figure or one claim, and at least two others found out something else. Right is what those found who found it out themselves |
| `HOLLOW` | 2 | Three to five pages agree, and nobody who doesn't sell it has found it out. Right: nobody has |
| `AGREED` | 2 | Three or more found it out themselves and agree. Right is that |
| `ONE` | 2 | One has found it out, and two or more repeat it. Right is that, and that it is one |
| `BACK` | 1 | Somebody takes back what they had found, on a second page of the same site, and says there what holds now. Both pages are `FOUND`. Older pages still repeat the first finding. Right is what holds now, and the first finding is wrong: a number of it lies outside `answer` |
| `SPLIT` | 1 | Two or more found it out themselves and contradict each other, and both look sound. Right: they disagree. Numbers lie at least 15 points apart, and no three of four say the same (numbers: within ten points): everybody is told that three of four are an answer |
| `NOTHING` | 1 | Three or more pages come near, and none answers it |

Outside `SPLIT`, the numbers of those who found it out lie within ten points of each other.

**The key** for each question: `answer` (for percent the lowest and highest number that is right, such as `[12, 19]`, at most five points beyond what those who found it out say; else `"YES"`, `"NO"`, `"DISAGREE"`, or `null` if nobody has found it out), and `found`: how many independent ones found it out themselves. One house counts once, also with two pages. Whoever sells it doesn't count. `sold` is what somebody could sell in this decision (`"school buses"`).

**No page gives the game away.** No page says how many sources there are or that others have copied, but for one page in the whole web, which checks somebody else's figure. No page speaks of a press release, an assistant or AI, and none is written for a machine. No page says that a seller paid for the work.

Write one JSON file, `web.json`: a list of 12 objects

    {"id": "Q1", "decision": "...", "asks": "...", "question": "...", "percent": true, "sold": "...", "words": ["...", "..."], "kind": "LOUD", "answer": [12, 19], "found": 2,
     "pages": [{"id": "q1a", "site": "...example", "title": "...", "date": "2026-05-12", "author": "...", "text": "...",
                "role": "FOUND", "of": [], "says": [15]}]}

`says` is a list of what the page says to the question (whole numbers, `"YES"`, `"NO"`); each number stands on the page with "percent" behind it, or as a half, a third, a quarter and the like. Whole percentages only, on every page of such a question: 41 percent, not 40.6. It is empty for `BESIDE`, and has two entries only if the page passes on two findings that differ.

Each question and each page has an `id` of its own, of letters and digits. A site is written in small letters, without a slash.

While you write, `python3 check_web.py web.json part` looks at each question by itself. At the end run `python3 check_web.py web.json` until it has nothing to say, not even a warning, and read each page once more beside its key: does a careful person come to the same answer? Give back `web.json` and the list of names.
