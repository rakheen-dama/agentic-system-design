# Ask a person first, with LangChain4j

Imogen has six seats at the Bellwether Theatre (invented), £192 in all. Two of her party are ill, and she asks for their £64 back. A refund
needs a person's yes, so the agent's card waits. Meanwhile a colleague at the counter refunds the £64. Then the manager clicks yes. **The agent
pays all the same: £128 for two seats.**

> **A yes is for what somebody read, not for a tool call.**

LangChain4j holds the question, for days if need be, and lets one answer through. It can't know that the order has changed. With eight wordings
of her letter, the form in its docs paid £128 eight times. One more condition in the tool's `update`, the version of the order that the manager
read, refused all eight late yeses: £64 stayed £64.

Where the framework doesn't help: a yes that is lost, because the app dies or the database fails before the money moves, can't be given again.
By hand it can: a tool writes a card, and the click pays it in one transaction. That version did as well on every letter. **With one tool and
one database, start there.**

Tool approval is [experimental](https://docs.langchain4j.dev/tutorials/tool-approval) in LangChain4j (here 1.25.1): names and behaviour may
still change.

## What to expect

`qwen3.5:4b`, a small local model. "The form in the docs" is the web example on LangChain4j's page, with our prompt and a refund in place of its
bank transfer. All three columns share the prompt and the settings; what differs is the code after the model's call.

| | The form in the docs | With the version | By hand |
|---|---|---|---|
| The order changes before the yes, 8 letters | **£128, all 8** | £64, all 8 | £64, all 8 |
| Right, of letters we knew / of fresh ones | played the late ones only: 0 of 5 / 0 of 3 | 23 of 24 / 10 of 10 | 23 of 24 / 10 of 10 |
| The app dies after the yes, before the money | not tried | £0, and **the yes can't be given again** | £0, and the same yes pays £64 |

**The £128 isn't LangChain4j's fault:** it ran the call that was approved. Nor the model's: £64 was right when it asked. But the page doesn't
mention that the order can change while a card waits, so that is yours to close.

## Use it when, and when not

- **LangChain4j's approval** when several tools need a yes, or the agent has work left after it. We expect it to gain there; we didn't measure it.
- **By hand** with one tool and one database, as here.
- **Neither is enough** if you need roles, a time limit, or a run that goes on after a crash:
  [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop) has them, with a workflow engine. Nor if the money moves in another system, where
  one `update` can't both compare and pay: [`exception-handling-recovery`](../../agentic-patterns/exception-handling-recovery).
- **Not with Quarkus yet:** there `requiresApproval` runs the call without asking, says
  [the page](https://docs.langchain4j.dev/tutorials/tool-approval).

## The episode

| | **The manager said yes, and the customer was refunded twice** |
|---|---|
| The failure | `refunded: £128`, under a card for two seats |
| Put right | `Nothing was refunded now: the order has changed since a colleague looked at it. Refunded so far: £64.` |
| The rival | `by-hand`: the same letter, the same click, the same answer |
| Steps, with seconds | `page` 3, `ours` 2, `by-hand` 2, `restart` 5; each works alone after `up` (3 to 7, the very first time longer) |
| Code on screen | `Page.Tools.refund`, `BoxOffice.refund`, `Cards.answer`, `Desk.decide`, `ByHand.decide` |
| Take away | A yes is for what somebody read, so let it count for that version only |

**The fix is one condition.** The tool in [the docs' form](src/main/java/com/agenticsystemdesign/approvals/page/Page.java) already refuses more
than was paid. [Our till](src/main/java/com/agenticsystemdesign/approvals/BoxOffice.java) adds `and version = ?`:

```sql
update orders set refunded = refunded + ?, version = version + 1
where id = ? and ? between 1 and paid - refunded and version = ?
```

Every change raises the version, the agent's own refund too. The click brings along the version that stood beside the card, and
`InvocationParameters` carry it to the tool; the model never sees it. That is all the filmed failure needs.

**The rest of [`Desk`](src/main/java/com/agenticsystemdesign/approvals/Desk.java) is there so that the answer to a click is true:**

1. The click is written on the card first. Of two clicks, one counts.
2. The till writes what it did on the card, in the transaction that pays.
3. The person gets that sentence, and never the model's words.
4. The card shows only the amount. The docs' example shows the arguments as the model wrote them, although the page's own
   [security notes](https://docs.langchain4j.dev/tutorials/tool-approval#security-notes) say to show only what the person needs.

## Run it

You need macOS or Linux, a JDK (17 or newer; Gradle fetches Java 25 itself), `curl`, `jq` and [Ollama](https://ollama.com). No Docker, no key.

```bash
ollama serve                                    # in its own terminal
ollama pull qwen3.5:4b                          # once, 3 to 4 GB
frameworks/approvals/demo.sh up page ours       # the failure, and the same put right
frameworks/approvals/demo.sh by-hand restart    # the rival; kill -9 while a card waits
frameworks/approvals/demo.sh down               # stops the app on 127.0.0.1:8138
```

Lines marked `DRAFT, unchecked` are the model's words. The other lines about money are written by code. `restart` shows that a waiting card
survives; the lost yes is shown by [`KillTest`](src/hardeningTest/java/com/agenticsystemdesign/approvals/KillTest.java), not by the demo.

| To try your own | Body, as JSON |
|---|---|
| `POST /letters` | `{"form": "ours", "message": "..."}`; the forms are `page`, `ours` and `by-hand` |
| `GET /cards` | The open cards, each with its order, version and letter, and every yes that nothing came of |
| `POST /cards/{id}` | `{"yes": true, "read": 1}`, or `{"yes": false, "read": 1, "reason": "..."}`; `read` is the order's version |
| `POST /counter`, `POST /reset` | `{"pounds": 64}` is a colleague's refund; `{}` starts afresh |

**Before you copy this:** nobody checks who clicks. Put Spring Security in front of `/cards` first.

## What LangChain4j does, and what you still write

| You no longer write | You still write | Test in [`ApprovalsTest`](src/test/java/com/agenticsystemdesign/approvals/ApprovalsTest.java) |
|---|---|---|
| The pause: the open call is stored with the conversation | A store for the conversation, three short methods | `aCardOutlivesTheApp` |
| The check that an answer belongs to this question, and that the call wasn't changed | The version, in the tool's `update` | `aYesCountsOnlyForTheOrderThatWasRead` |
| Running the approved call with its arguments, whatever the tool | A card: LangChain4j keeps no list of what waits | `everyRefundAsksAPersonFirst` |
| | What came of the click, written where the money is | `theSameYesPaysOnce` |
| | Handlers for a tool that fails; by default the model reads the exception's text, SQL included | `ifTheTillFailsTheAnswerSaysSoAndNothingIsPaid` |

**The model doesn't write after a yes.** LangChain4j would let it go on by itself. In earlier trials, with two other wordings of the prompt, its
letter was right about the money 16 of 16 times when the yes had paid. But after a no, one wording had 3 of 5 letters say that the money had been
refunded ([first](../../tasks/course-modules/approvals-probe/raw/round-1/live-ours.txt),
[second](../../tasks/course-modules/approvals-probe/raw/round-2/live-ours.txt)). So the tool has `ReturnBehavior.IMMEDIATE`, and what the model
writes after a no isn't used. The price: nobody writes to the customer after a click. If your agent has more to do after the yes, leave
`IMMEDIATE` out, and still take the answer to the click from the card.

**With Spring AI** (2.1 and later) the pause is the same: `@Tool(requiresConfirmation = true)`. You store the paused reply yourself and run the
decided calls yourself. A yes used twice pays twice, unless you record that it was used;
[its page](https://docs.spring.io/spring-ai/reference/tools/confirmation.html#security) says so. The version goes into the tool in the same way.

## By hand

The tool writes a card, and [the click](src/main/java/com/agenticsystemdesign/approvals/byhand/ByHand.java) pays what stands on it. LangChain4j
still runs the model and the tool, but no approval:

```java
transaction.executeWithoutResult(status -> { // click, money and what came of it: all or nothing
    Card card = cards.answer(said);
    if (said.yes()) {
        office.refund(letter.orderId(), Integer.parseInt(card.request()), card.id(), said.read());
    }
});
```

If this fails halfway, the card is still open, and the same yes counts. With LangChain4j it can't be one transaction: it removes its question
before the tool runs, and [that must be committed at once](https://docs.langchain4j.dev/tutorials/tool-approval#requirements-and-limitations).
A lost yes stays in `GET /cards`, so somebody can see it, look at the order, and send the letter again.

Nine AI agents read both versions, without being told which was which. **All nine would rather look after the one by hand:** a failure leaves an
open card, and from the click to the money it is a few lines of plain Java and SQL. For a second tool, or a letter after the yes, they found
LangChain4j better; that wasn't measured. [What they said](../../tasks/course-modules/approvals-readers/README.md).

## Results

`qwen3.5:4b`, thinking off, temperature 0, Ollama 0.40.26, Apple M1 Pro, 2026-12-31. One run; a second one of the known letters gave the same
counts. The docs' form played only the late letters.
The shadow cost is what the tokens would cost at Claude Haiku 5.5's price; local ones are free.

| Letters | Version | Right | Wrong, and it says so | Wrong, and nothing says so | Model calls | Model time | Shadow cost |
|---|---|---|---|---|---|---|---|
| **24 known**, in use while the prompt was written | `page`, the docs' form | 0 of 5 | 0 | 5 | 10 | 10 s | $0.0006 |
| | `ours`, with the version | 23 of 24 | 0 | 1 | 30 | 36 s | $0.0019 |
| | `by-hand` | 23 of 24 | 0 | 1 | 24 | 26 s | $0.0014 |
| **10 fresh** | `page`, the docs' form | 0 of 3 | 0 | 3 | 6 | 10 s | $0.0005 |
| | `ours`, with the version | 10 of 10 | 0 | 0 | 10 | 15 s | $0.0007 |
| | `by-hand` | 10 of 10 | 0 | 0 | 10 | 14 s | $0.0007 |

- **Right** means that code found what was written down before the run: the cards, the answer to the click, and the money. The model reads the same
  on both sides, so equal rows say that the code after it holds, not that either form reads letters better.
- **The fresh letters** are by an AI agent that saw no prompt, no code and no older letter; a short summary of our older theatre module was in its
  context.
- **The one wrong letter,** on both sides: "how much would we get back for his seat?" became a card for £32. A person said no, and nothing was
  paid.
- **The six extra calls** of `ours` come after a no, when the model may propose something else. It never did.
- **The filmed letter** gave £128 in 8 of 8 runs, word for word the same, so that is one observation. The eight late letters say more.

**The model's own drafts are why code writes the line above them.** Nine letters got no card, only a draft. One draft, the same on both sides, says
"I've processed your refund ... £64", though nothing was asked for or paid. One invents a deadline for refunds. Four state what the model can't
know: a lift, a coat room, and doors that open at 12:30 in one letter and at 14:00 in another. Two readers (AI agents) who didn't know the version
went through them ([known](saved/known-letters-5617e2a5a8a0-drafts.json), [fresh](saved/fresh-letters-d30b75f822c5-drafts.json)). Above each one stands
`This letter moved no money. No refund was asked for. Refunded so far: £0.` Don't send drafts that nobody has read.

```bash
./gradlew :frameworks:approvals:build                             # all tests that need no model
./gradlew -q :frameworks:approvals:liveTables                     # prints the table from saved/, without a model
./gradlew :frameworks:approvals:liveTest --tests '*knownLetters'  # asks again: 85 s; '*freshLetters' for the ten
./gradlew :frameworks:approvals:hardeningTest --tests '*KillTest' # the app killed before and after the money
cat frameworks/approvals/saved/filmed-letter.txt                  # eight times demo.sh page
```

## Limits

**Who and where**
- No sign-in, no roles, no time limit, no changing the amount.
- Orders, cards and conversations are in one H2 file, for one process at a time. For more, take a database server. LangChain4j's page
  [warns](https://docs.langchain4j.dev/tutorials/tool-approval#tool-approval-in-a-web-application) that two processes can run one approved call
  twice; here the card lets one click through in any process.
- H2 needs `WRITE_DELAY=0`. By default a payment can reach the disk half a second after you have reported it.

**What a yes covers**
- The version covers the order, and nothing else, such as a performance that is over. Any change to the order refuses the yes, a harmless one too.
- `read` is what the client sends. Nothing can prove what somebody read.
- After a refused late yes the card is closed. If the refund is still right, send the letter again.

**When something goes wrong**
- In `GET /cards` a yes that is still running looks like a lost one. So look at the order before you send a letter again.
- If the app dies after LangChain4j has stored its question and before our card is written, a letter waits and nobody is asked.
- An amount that can't be read makes no card. The answer to the letter says that nobody will be asked.
- If the model asks for two refunds at once, both are shown and the version lets only the first one pay. By hand these are two cards, and the
  answer to the letter names one.
- By hand, LangChain4j turns the amount into a number before our code sees it. An absurd one, written as text (`"1e99999999"`), keeps it busy past
  our time limit. No model wrote one.

## Further reading

- LangChain4j, [Tool approval](https://docs.langchain4j.dev/tutorials/tool-approval), and for a workflow step that waits for a person,
  [Human-in-the-loop](https://docs.langchain4j.dev/tutorials/agents#human-in-the-loop)
- Spring AI, [Tool call confirmation](https://docs.spring.io/spring-ai/reference/tools/confirmation.html)
- H2, [WRITE_DELAY](https://h2database.com/html/commands.html#set_write_delay)
