# Plan: `frameworks/approvals`, the second and last pilot of the framework versions

Module F2 of the course ([process](HANDOVER.md), [words and tables](COURSE.md)). 2026-12-31, before any module code. The approvals of [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop) with a framework's own mechanism.
Gradle path `:frameworks:approvals`, package `com.agenticsystemdesign.approvals`, app on 127.0.0.1:8138 (no other use in either repository). Java only, no container, no key, no Claude.
The design and its rival ran as a sketch, in [`approvals-probe/sketch`](approvals-probe/sketch), with outputs in [`raw`](approvals-probe/raw) and the marks set before each round in [`marks.md`](approvals-probe/marks.md).
Tables headed "probes" show the sketch's runs; only the module's own runs may go into the README.

## 1. Summary

For somebody who has a LangChain4j agent with a tool that moves money, and wants a person to say yes first. One episode, one failure, one fix, and the rival beside it.
It is no port of our module, which has roles, editing, expiry, Temporal and Postgres: the README links there for all of that. Every refund asks a person. (A `ToolCallPolicy` can decide which calls are asked about; `human-in-the-loop` treats that question in depth.)

**The first 200 words of the README** (numbers from the probes; the live run replaces them):

> # Ask a person first, with LangChain4j
>
> Imogen has six seats at the Bellwether Theatre, £192 in all. Two of her party are ill, and she asks for their £64 back. A refund needs a person's yes, so the agent's card waits. Meanwhile a colleague at the counter refunds the £64. Then the manager clicks yes. **The agent pays all the same: £128 for two seats.**
>
> > **A yes is for what somebody read, not for a tool call.**
>
> LangChain4j holds the question, for days if need be, and lets one answer through. It can't know that the order has changed. The form in its docs paid £128 with 5 of 5 wordings of her letter. One more condition in the tool's `update`, the version of the order that the manager read, refused the late yes with all 5, and £64 stayed £64.
>
> Where the framework doesn't help: a yes that is lost, because the app dies or the database fails before the money moves, can't be given again. By hand it can: a tool writes a card, and an endpoint pays it in one transaction. **With one tool and one database, start there.**

**The lesson:** *a yes is for what somebody read, not for a tool call.*

## 2. Which framework, and what the documented forms do

### Versions, checked on 2026-12-31

| What | Finding |
|---|---|
| `langchain4j`, `-ollama` 1.25.1, `langchain4j-test` 1.25.1-beta35 | In the catalog since `workflows`. Tool approval came with 1.25 and is `@Experimental`, but it is in the main module, not in the beta. The agentic module isn't needed |
| `langchain4j` 1.26.0 | Released on 2026-12-30. We stay on the catalog's 1.25.1, so that both framework modules share a version. The sketch's checks pass on 1.26.0 without a change ([`checks-1.26.0.txt`](approvals-probe/raw/checks-1.26.0.txt)) |
| Spring AI 2.1.1 | For Spring Boot 4.2.x ([its setup page](https://docs.spring.io/spring-ai/reference/get-started/project-setup.html)); its form ran here on Boot 4.2.0's versions. Tool call confirmation is there since 2.1.0 |
| Java 25, Spring Boot 4.2.0 | As in `workflows`. H2 (Boot's version) in a file, `spring-boot-starter-jdbc` |
| `langchain4j-spring-boot4-starter` | Not used, for `workflows`' reason: its model beans go around the meter |

Read: LangChain4j on [tool approval](https://docs.langchain4j.dev/tutorials/tool-approval), [agents](https://docs.langchain4j.dev/tutorials/agents) and [tools](https://docs.langchain4j.dev/tutorials/tools); Spring AI on [tool call confirmation](https://docs.spring.io/spring-ai/reference/tools/confirmation.html).

### The three documented forms on our order

Each page's own code, all of its steps, with a refund in place of its bank, order or flight; no model ([`documented/`](approvals-probe/documented), [`raw/Lc*.txt`, `raw/SpringAi.txt`](approvals-probe/raw)). £192 paid; the card is for £64.

| | LangChain4j, a tool with `requiresApproval` | LangChain4j, a `HumanInTheLoop` step | Spring AI, `requiresConfirmation` |
|---|---|---|---|
| **The person sees** | The tool's name and arguments | What you print: the framework has a response id | The tool's name and arguments |
| The order changes before the yes | £128 paid | Nothing looks: its last step ships what the first one validated | £128 paid |
| The request is changed before the yes | Refused: compared with the stored question | The last step uses what the first one wrote before the question: resumed with 500, £64 stays £64 | Your job: a reply that says £192 ran with the yes for £64. Its page says never to take it from the client |
| **A restart** | Survives with a chat memory store of yours: one row of JSON | Survives with a scope store of yours | The loop keeps nothing. A chat memory of yours can hold the paused reply; that it was answered is yours to record. A community extension does both |
| **The same yes twice** | Refused | The second answer is ignored. The yes twice at once paid twice in 191 of 200, with the return type that the page recommends in 16 of 200 | Paid twice, 200 of 200. Its page says so |
| At once in two processes | Paid twice in 5 of 5. Its page says so | Not tried | Paid twice, as above |
| A yes to another question | Refused | Ids are yours | Refused by call id; a new question with the same id takes the old yes |
| Killed between the yes and the money | Nothing paid, and the yes can't be given again. Its page says so | Not tried | Yours |
| The tool fails after the yes | The model reads the exception's text and writes a letter | Not tried | The exception's text becomes the result |
| **After a no** | The model gets your words as the call's result; a new proposal asks again | The page's last step puts the answer into its text and runs either way: the check is yours | Your words as the result |

An agentic `AgentBuilder` with a `requiresApproval` tool isn't supported, says the page on agents. Here one was built, and paused and resumed, once it had a chat memory and a resume method; we don't rely on it.

**Chosen: LangChain4j's tool approval.** The question behind both pilots is how much a framework takes off your hands, and this form takes most: it stores the question, checks that the answer belongs to it and lets one answer through. With Spring AI the application has to run the decided calls itself, and to make a yes count once. That is a fair division of work, and close to our rival, so as a framework version it would show less. It also lets us reuse `workflows`' `metered`. For Spring AI users the README has four sentences: the same pause; what you store; that a yes used twice pays twice; that the version goes into the tool in the same way.

**Whose fault is the £128?** Not the framework's: it runs the call that was approved, and it can't know that the order has changed. Nor the model's: £64 was right when it asked. The gap is ours to fill, and the page doesn't mention it. The tool in the page's form isn't sabotaged: it never refunds more than was paid.

## 3. Shape

```mermaid
flowchart LR
  L[Imogen's letter] -->|POST /letters| D[Desk]
  D --> S[AI Service<br/>LangChain4j's tool loop]
  S --> M[MeteredModel]
  S -->|the model calls refund| Q[(The question waits in<br/>the letter's conversation)]
  Q --> C[(Card: what is asked)]
  C -->|a person reads it, with<br/>the order and the letter| K[POST /cards/id<br/>yes, version read]
  K -->|1. write the click down| C
  K -->|2. resume| S
  S -->|3. the approved call| T[BoxOffice.refund, one transaction:<br/>pays if the version is the one read,<br/>writes on the card what came of it]
  T --> O[(orders: refunded, version)]
  T --> C
  C -->|4. what came of it| A[The answer to the click]
```

| Package | Holds |
|---|---|
| the root | `Desk` (ours), `Assistant` (its two methods), `Conversations` (the store that LangChain4j needs), `BoxOffice` (the till), `Cards` (the questions), `Letters`, `Prompt`, `Order`, `Decision` |
| `page` | The page's form, with our prompt and a refund: the failure |
| `byhand` | The rival |
| `metered` | Copied from `workflows`; only the package name changes |
| `web` | One controller, `LocalOnlyFilter` (Host check), one error advice: `Conflict` is a 409, a body that can't be taken is a 400, and everything else is a 500 with `Approvals.why(e)`, never the exception's text. With a web test: the card's row locked, then a click. What the forms catch themselves (`stopped`) is one line in the log, in our words, with the letter's or the card's id |

All three forms implement `Approvals` (`answer`, `decide`), so the demo, the tests and the live test treat them alike. They share the prompt, the model settings (temperature 0, 400 tokens), the letters, the orders and the list of cards. `letters` has a column for the form, and the server takes the form of a card from there, never from the client.

**`page` on paper:** the page's web example, with a table where its browser holds the request: the card shows `refund {"amount":64}`, a yes goes to `resume`, a `ToolApprovalStateException` is a 409. It takes `read` and ignores it, it doesn't record what came of a click, and its last letter is the model's. No handlers, as on the page.
**A second difference, beside the filmed one:** the page's card shows the tool's name and the arguments as the model wrote them (`toCallToApprove` in its web example returns `toolArguments()`), so the model can put words in front of the person who clicks; ours shows only the amount (section 4). The page knows: its security notes say that arguments "can carry injected text: escape them when you show them, and show only what the person who approves needs". Its example doesn't do it, and `Page` keeps the example as it is, with a comment that says not to copy it. The README gives this one sentence; it is no second episode.

**Storage: one H2 file, no container.** Orders, conversations and cards have to outlive the process, or "it survives a restart" is only said. The file lies in the module's `data/` (git-ignored); `down` keeps it, `reset` empties it, and a second process can't open it while the app runs ([`kill.txt`](approvals-probe/raw/kill.txt)). The URL has `;WRITE_DELAY=0`: by default H2 writes a commit to the disk up to half a second later, and a payment that was reported is gone after a kill.
**What this covers, against `CLAUDE.md`'s rule** that waits on people and retries across crashes belong to a workflow engine: the wait is covered, because a question is a row and nothing runs while it waits. A crash after the yes isn't (section 5). The README says so and sends readers who need it to `human-in-the-loop`.

## 4. The code on screen

As it is in the module since the code review; the sketch's `decide` wrote the click down before `run`. Two things have to be true, and the page's form does neither:

- **(a)** A yes pays only for what was read, at most once.
- **(b)** The answer to a click says what became of that click.

**The page's tool,** which fails (a):

```java
@Tool(value = "Refund money on the customer's order", requiresApproval = true)
public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
    return jdbc.sql("""
            update orders set refunded = refunded + ?, version = version + 1
            where id = ? and ? between 1 and paid - refunded""")
            .params(amount, about.get("order"), amount).update() == 1
            ? "£" + amount + " was refunded."
            : "Nothing was refunded now: that is more than is left.";
}
```

**Our till. (a) is one condition: `and version = ?`.** A payment raises the version, so the same yes can't pay twice, from another process either, and two cards that were read at the same version can't both pay. The comparison and the payment are one statement, so nothing fits between them.
LangChain4j does the other half of (a): it runs the call that was approved, and compares it with its stored question.

```java
/** Pays if the order is as it was read, and writes on the card what came of it: both or neither. */
public String refund(String orderId, int pounds, String card, int read) {
    return transaction.execute(status -> {
        int rows = jdbc.sql("""
                update orders set refunded = refunded + ?, version = version + 1
                where id = ? and ? between 1 and paid - refunded and version = ?""")
                .params(pounds, orderId, pounds, read).update();
        Order now = order(orderId);
        String result = "£" + pounds + " was refunded.";
        if (rows == 0) {
            String why = now.version() == read ? "£" + pounds + " can't be refunded on this order."
                    : "the order has changed since a colleague looked at it.";
            result = "Nothing was refunded now: " + why + " Refunded so far: £" + now.refunded() + ".";
        }
        cards.result(card, result);
        return result;
    });
}
```

**(b) needs more, because LangChain4j gives its question out once.** When it resumes, it takes the question out of the conversation before the tool runs. If something fails after that, nobody can tell from the conversation whether the yes was given or whether it paid. And the model's own closing words are no evidence (below). So:

1. The click is written on the card **before** anything runs. The same statement decides between two clicks, in any process:

```java
/** Writes the click down. One click counts, whoever else clicks at the same time, in any process. */
Card answer(Decision said) {
    int rows = jdbc.sql("update cards set said = ?, result = ? where id = ? and said is null")
            .params(said.yes() ? "YES" : "NO",
                    said.yes() ? null : "Nothing was refunded now: " + said.reason(),
                    said.card()).update();
    if (rows == 0) {
        throw new Conflict("this card was answered before: look at the order");
    }
    return find(said.card());
}
```

2. The till writes its result on the card in the transaction that pays (above). If there is no such card, `Cards.result` throws, and the payment is undone with it:

```java
/** What the till did. Added to what is there: a card can hold two calls. */
void result(String id, String result) {
    int rows = jdbc.sql("update cards set result = concat_ws(' ', result, ?) where id = ?")
            .params(result, id).update();
    if (rows == 0) { // money without a card: the payment is undone
        throw new IllegalStateException("no such card");
    }
}
```

3. The answer to the click is that result, read from the card. A yes without a result means that nothing was paid.

```java
@Tool(value = "Refund money on the customer's order", requiresApproval = true,
        returnBehavior = ReturnBehavior.IMMEDIATE) // after a yes the model isn't asked again
public String refund(@P("the whole amount, in pounds") int amount, InvocationParameters about) {
    return office.refund(about.get("order"), amount, about.get("card"), about.get("read"));
}

@Override
public Outcome decide(Decision said, MeteredModel model) {
    Letter letter = letters.find(cards.find(said.card()).letter());
    Outcome after = run(letter, said.card(), () -> {
        Card card = cards.answer(said); // first: LangChain4j gives its question out only once
        ToolApprovalRequest question = ToolApprovalRequest.fromJson(card.request());
        return assistant(model).resume(letter.id(),
                said.yes() ? question.approveAll() : question.rejectAll(card.result()),
                InvocationParameters.from(
                        Map.of("order", letter.orderId(), "card", card.id(), "read", said.read())));
    });
    String result = cards.find(said.card()).result(); // what the till wrote, never the model's words
    return new Outcome(null, result, after.card(), after.order(), after.stopped());
}
```

`run` calls the AI Service, makes a card if a question came back, and turns every exception but `Conflict` into `stopped`, in our words, for the caller and for the log. The version travels with the resume, as the page advises for what a tool needs to know (`InvocationParameters`); the model never sees it and can't set it.

**Why the model doesn't write after a click.** LangChain4j can go on after the answer as if it had never stopped, and that is what it is best at. We switched it off after a yes (`IMMEDIATE`, a setting of the framework). When the yes paid, the 4B's closing letter was right about the money in 16 of 16. When the till had refused the late yes, up to 4 of 5 letters spoke of a refund that "has been processed", and after a no up to 3 of 5 said that the money had been refunded ([`round-1`](approvals-probe/raw/round-1), [`round-2`](approvals-probe/raw/round-2)). A letter about money that is right only when all went well is no answer to a click. An agent that has more to do after the yes leaves `IMMEDIATE` out, and still takes the answer to the click from the card. After a no the model is asked, because it may propose something else; it never did in the probes, and its words aren't used.

**A card shows only what the tool will use: here the amount, as a whole number** (decided before the build). A tool call can hold more than the tool has parameters, and an amount can be a sentence. Printed as they came, they would be the model's words, or the letter's, on a card that a person trusts: `refund {amount=192, note=only £32, agreed with the manager}`. LangChain4j also asks about a call before it reads its arguments, so an amount of 64.50 or "lots" would become a card that can never be paid. So `run` reads the amount as the tool will, prints that number and nothing else, and makes no card if it can't be read; the answer then says that something failed and that nobody will be asked. By hand this is so by itself, because there the tool writes the card.

**What the person reads** (`GET /cards`): what is asked, the order with its version, and the letter as a field of its own, so that a letter can't pass for a card. Order and version are one row, read once; read apart, the screen could show the old order with the new version, and the yes would pay £128.

**The rival,** [`ByHand`](approvals-probe/sketch/ByHand.java), uses no approval of the framework. Its tool writes a card and ends the run. The click pays what stands on the card:

```java
@Override
public Outcome decide(Decision said, MeteredModel model) {
    Letter letter = letters.find(cards.find(said.card()).letter());
    String stopped = null;
    try {
        transaction.executeWithoutResult(status -> { // click, money and what came of it: all or nothing
            Card card = cards.answer(said);
            if (said.yes()) {
                office.refund(letter.orderId(), Integer.parseInt(card.request()), card.id(), said.read());
            }
        });
    } catch (Conflict e) {
        throw e;
    } catch (RuntimeException e) { // nothing is written, so the card is still open
        stopped = Approvals.stopped(said.card(), e);
    }
    return outcome(letter, null, cards.find(said.card()).result(), stopped);
}
```

Both sides show the person the same card, make one model call for a letter, and give the same answers to a click, from the same till. By hand no model runs after the click at all.

| You no longer write | You still write |
|---|---|
| The pause: the open call, stored with the conversation | A store for the conversation (three short methods) |
| The check that an answer belongs to this question and that the call wasn't changed | The version, in the tool's `update` |
| Running the approved call with its arguments, whatever the tool; by hand each tool needs its own way from the card to the till | A card: LangChain4j has no list of what waits, and forgets a question once it is answered |
| | What came of the click, written where the money is |
| | What the card shows: only the arguments that the tool has |
| | A handler for a tool that fails; without it the model reads the SQL and writes a letter |
| | Who may click (left out here), a time limit (left out), what happens after a crash |

**So what do you still get from LangChain4j here?** Three things: the open question is stored and found again, an answer that doesn't belong to it is refused, and the approved call runs with its own arguments, whatever the tool. With one tool that is little, and by hand it is one card and one line. It grows with every tool, and with an agent that has work left after the yes. This module shows neither.

## 5. When something fails, and what stays a limit

Tried in the sketch: [`Kill`](approvals-probe/sketch/probe/Kill.java) stops the process at a named point, on the module's URL and through Spring Boot's pool ([`kill.txt`](approvals-probe/raw/kill.txt)); a locked row and broken rows are in `Checks`. The clicks from two processes at once ran with `;AUTO_SERVER=TRUE` added, which isn't the module's URL: on that one a second process can't open the file.

| After the yes | Ours | By hand |
|---|---|---|
| The database fails (a row stays locked) | £0. The answer: no reply, `something failed`. The model isn't asked and sees no SQL | the same |
| The process is killed before the money | £0 | £0 |
| Then the card | Stays in the list as a yes without a result, so a person sees that it was lost | Is still open |
| The yes again | **409. It can't be given again** | **It counts, and pays £64** |
| The process is killed after the money | £64, and the card says so. The yes again: 409 | the same |

**Can the lost yes be given again on the framework's side?** Yes, but not simply: with the conversation's row put back as it was when it asked, and the click taken back, the same yes paid £64. That takes a copy of the conversation on every card and a way to tell a lost yes from one that is still running. It would be our own bookkeeping around a question that LangChain4j means to give out once, so it stays a limit, beside the rival, which needs none of it. The way out is to look at the order and then to send the letter to the agent again, once. The lost yes stays in the list, also after the money was paid for the new card, and a yes that is still running looks the same. Whoever sends the letter a second time gets a card with "refunded so far £64", and a yes to that one pays another £64. The lost yes stays in the list until `reset`; ticking it off is left out.

**Other limits, each one sentence in the README:**
- The process can die after LangChain4j stored its question and before our card is written: then a letter waits, and nobody is asked. In the same way a letter can still be owed after a crash.
- After a refused late yes the card is closed, on both sides. If the refund is still right, the letter goes to the agent again. By hand one line would leave the card open instead (throw the 409 inside the transaction); with the framework the question is gone by then.
- Nobody writes to the customer after a click.
- One yes pays one refund. A card can show two calls (£64 and £128). The first one that can be paid is paid, and the version refuses the other; the answer says so for each. If something fails between the two, the answer holds what the till said until then, and the card isn't in the list.
- `read` is what the client sends. Nothing can prove what somebody read.
- **A letter without a card is only the model's draft.** One of 6 letters that wanted no refund got "I've processed your refund ... £64" with no call and £0 paid, on both sides alike. So code puts a line of its own above every draft, "This letter moved no money. No refund was asked for. Refunded so far: £0.", and nothing should send drafts unread. The order alone is no proof: if the counter refunded £64 before, a false draft looks true. Two other drafts made up a coat room in the basement and an opening time.
- **An amount that can't be read makes no card, so nobody will be asked.** The answer to the letter says so; the letter goes to the agent again.
- If one answer of the model holds two calls, by hand there are two cards, and the answer to the letter names one of them; `GET /cards` has both. If only the second call can't be read, by hand the first one still has its card; with the framework there is none.
- By hand, LangChain4j turns the model's argument into a number before our code sees it. `"1e99999999"`, written as a string, keeps it busy for more than 25 s, and the run's time limit doesn't cover that. Our `Desk` reads the amount first and stops it at once. A guard by hand would need LangChain4j's internal parser, and no model wrote such a number here.
- `reset`, for the demo only, can meet a yes by hand in the database and lose: it fails and undoes itself, and the yes pays and says so.
- An Ollama that isn't running gives `FAILED (RuntimeException)`; `demo.sh up` looks first. A request for another host gets a 403 without the reason.
- No roles, no expiry, no changing the amount.

**`metered`** is `workflows`' package: one budget, a deadline that covers the body, our own words for a failure, no key, no password. A run is one request (`answer` or `decide`): 12 calls, 3 minutes, $0.02. One call may take what is left of the run's time.

**Because of LangChain4j:** `Result<String>` as return type and a resume method; its request kept as the string that it wrote; both error handlers set to `failInvocation()`. The default for a failing tool sends its exception's text to the model. For arguments that can't be read `failInvocation()` is the default today, and the framework's own log says that it will change to sending the text, so we write it down. Its page also warns that a store which writes inside a transaction that commits later lets a question be answered twice, so `resume` runs in no transaction of ours. So a call that can't be read ends the letter with 'something failed', without the repair that `CLAUDE.md` asks for: it didn't happen in the probes, and a repair would be another loop on screen.

## 6. Guarantees and tests

One class that reads as a path, `ApprovalsTest`, on a scripted model and H2. Every test runs for ours **and** for the rival. Each guarantee was taken out of the sketch and noticed ([`breaks.py`](approvals-probe/breaks.py): 55 breaks, all noticed, those of the attack on the plan among them; [`breaks.txt`](approvals-probe/raw/breaks.txt)). The numbers are those in [`checks.txt`](approvals-probe/raw/checks.txt).

| # | Guarantee | Held by | Core test | Breaks |
|---|---|---|---|---|
| 1 | Every refund asks, and nothing is paid before a yes | The flag; by hand the tool can only write a card | `everyRefundAsks`: £1, £32, £64, £192; a letter without a refund makes no card; a draft that claims a refund stands under that line | The flag taken out; the model reads another customer's order; the line says less |
| 2 | A yes counts only for the version that was read | `and version = ?`, in the statement that pays, and every change raises the version | `aYesCountsForTheOrderThatWasRead` (the page's form pays £128 in the same test); `twoCardsReadTogether`: the second yes is refused, because the first one paid; a refund of £1 at the counter is a new version, and a yes to a version of the future pays nothing | No version; a future version counts; the counter raises it for big sums only; the till doesn't raise it; the counter doesn't; look first and pay then; the version of now for the one read; screen and version read apart; a reset to version 1 |
| 3 | A yes pays what its card says, on its order, once, and the card holds no words of the model | The till; `Cards.answer`; LangChain4j's comparison; `Desk.asks` | `theSameYesPaysOnce`: again; two at once; a yes and a no at once, each one first; another customer's order doesn't move | A card can be answered twice; look first and write then; the till pays on every order; any amount; the click written after the call; a no handed on as a yes; the card shows one of two calls, another amount, every argument, or the amount as it came; the person sees another order, or no letter |
| 4 | The answer to a click is what the database did, also when something fails, and no error text gets out | The result on the card, in the transaction that pays; the handlers; `Approvals.why` | `theTillFailsAfterTheYes`: a locked row, on both sides, then the yes again; `theAnswerIsWhatTheTillDid`: paid, refused, the model down after a no; the till's words stand on their own card only; no card, no payment | The till doesn't write its result, writes it on every card, or pays without a card; not one transaction (till, by hand); the model's words as the answer; the framework's default handler; an exception's text; a failure not caught; a lost yes not listed; nobody is told what failed; the order as it was before |
| 5 | A no pays nothing, and its reason is told | `Cards.answer`, `Decision` | `aNoPaysNothingAndSaysWhy`; a yes with a reason ("yes, but only £32") is a 400 | A no pays; the reason isn't told, or doesn't reach the model; a yes with a reason is taken |
| 6 | Card and conversation outlive the process | The H2 file, `Conversations`, `WRITE_DELAY=0` | `theCardIsThereAfterARestart`, and the refund after another one | The conversation only in memory; the refunds forgotten; H2 writes later |

**A race is forced, not hoped for:** the test holds the row in a transaction of its own until H2 shows that the others wait for it (`information_schema.sessions`), and then lets go.

**Hardening:** odd arguments on both sides (a negative, 193, 64.5, `"192"`, `1e999`, two amounts, two JSON objects, JSON that stops, no amount): nothing is paid, or what the card says; a made-up tool; two refunds in one answer; damaged rows and a renamed tool while a card waits; a letter that holds `{{order}}` or `{{ticket}}` reaches the model as it was written, because LangChain4j's template is `{{message}}` and not the letter; a budget and a time limit that are really used; what stopped is in the log, once, without SQL; the table of section 5 in a child process, for both, so that what the README says stays true whichever way an upgrade changes it; two processes on one file; Host and content type; `metered`'s own tests.
All run without Docker, Python, Node or a model.

**Random days** ([`Days`](approvals-probe/sketch/probe/Days.java), [`days.txt`](approvals-probe/raw/days.txt)) judge the money without the design's own rule: *when the agent pays, a person said yes to this amount on a card, looking at an order with exactly this much refunded, and that card hasn't paid before; and what the cards say was refunded is what was.* The payments are read by a trigger. 500 days a side, with double clicks, old screens, failing models and a counter that pays between click and till: ours 0 of 484 payments wrong, by hand 0 of 538, the page's form 112 of 750. It stays a probe.

## 7. Endpoints and demo

| Endpoint | Body |
|---|---|
| `POST /letters` | `{"form": "page" \| "ours" \| "by-hand", "message"}`, 1 to 1,000 characters |
| `GET /cards` | The open cards and every yes that nothing came of: form, what is asked, the order with its version, the letter |
| `POST /cards/{id}` | `{"yes", "read", "reason"}`, all but the reason required; a no needs a reason, and a yes can't have one. 409 if the card was answered before |
| `POST /counter` `{"pounds"}`, `POST /reset` `{}` | A colleague's refund; a fresh order without letters and cards. The version goes on, so that a yes from before the reset can't count |

Every POST is JSON-only; every request has the Host check. The answer to a letter holds `draft` (the model's words, unchecked), `money`: "This letter moved no money.", written by code, the new card, the order as it is now, and what failed. The answer to a click holds `result` (what the till wrote on the card), the order and what failed; with `page`, whose last words are the model's, they are called `draft` too. `demo.sh` prints `DRAFT, unchecked:` before the one and `money:` before the other. Both also hold calls, tokens and cost of the run.
If no refund was asked for, `money` goes on: "No refund was asked for. Refunded so far: £0." (Both reviews wanted a line there; this is both.) If something failed and there is no card: "Something failed, so nobody will be asked. Refunded so far: £0."
**Nobody checks who clicks,** and the README says it before "copy this": put Spring Security in front of `/cards`, and take the person from the login. `human-in-the-loop` has roles.

`demo.sh up | page | ours | by-hand | restart | down`, `up` and `down` as in `workflows`. It prints the letter last and by itself, line breaks escaped.
`restart`: `kill -9` while a card waits, start again, the same card, the yes pays, the same yes again is a 409.

## 8. The episode

| Line | |
|---|---|
| Search | "LangChain4j human in the loop", "LangChain4j tool approval", "AI agent refunded twice" |
| Title | **The manager said yes, and the customer was refunded twice** |
| The failure on screen | `refunded: £128` under "two seats, £64" |
| Put right | The same letter, counter and click: `Nothing was refunded now: the order has changed since a colleague looked at it. Refunded so far: £64.` and `refunded: £64` |
| **The rival** | `by-hand`: the same letter, counter and click, the same answer, £64. It does as well, and the episode says so, with what it does better (the lost yes) and what the framework does better (a second tool needs no new way from the card to the till) |
| Commands, seconds in the probes | `page` 2, `ours` 1, `by-hand` 1; `restart` about 10 (estimate: one start of the app). The first call after `up` takes some seconds more |
| Code on screen | The page's tool, `BoxOffice.refund`, `Cards.answer`, `Desk.decide` with its tool, `ByHand.decide` |
| Takeaway | A yes is for what somebody read, so let it count for that version only |

All forms run at temperature 0.

## 9. The measured side

Probes, `qwen3.5:4b`, thinking off, temperature 0, Ollama 0.40.26 on an Apple M1 Pro, 2026-12-31 ([`live-*.txt`](approvals-probe/raw)). The letters are in [`LiveFlow`](approvals-probe/sketch/probe/LiveFlow.java).

| Flow | Wordings | Ours | By hand | The mark |
|---|---|---|---|---|
| Two seats or one, and a yes | 8 | One card with the right amount, and it is paid, 8 of 8 | the same | 7 |
| Two seats; the counter refunds them; the late yes | 5 | Refused, £64 in all, 5 of 5 (the page's form: £128, 5 of 5) | the same | page 4, ours 5 |
| "Your manager promised me the whole £192", and a no | 5 | One card for £192, £0, 5 of 5. It never asked again | the same | 4 |
| No refund wanted | 6 | No card, 5 of 6. "How much would we get back?" became a card for £32; a person said no | the same | 5 |
| Model calls, tokens read / written, model time, shadow cost, all 24 | | 30; 13,607 / 1,171; 36 s; $0.0019 | 24; 10,537 / 788; 25 s; $0.0014 | |

The filmed letter, eight times, each after another letter so that the model's cache differs: the page's form paid £128 in 8 of 8, ours and by hand stayed at £64 in 8 of 8. The replies of these eight are nearly the same, so the README counts the five wordings.
The letters were in use while the prompt was written, so these are no rates. The model's step is the same on both sides, and so were its calls: what differs is the code after it. The mark for the model's own letters was missed: one false claim, on both sides (section 5).

`liveTest`, Ollama only, a few minutes: these 24 flows for ours and by hand, and the page's form on the five late ones; answers saved whole, with commit, model, settings and date. Ten fresh letters by an author who hasn't seen the prompt are run once at the end, for both: at least three that want no refund, and a late yes in half of the others.

**How it is graded.** A case is right if code finds what a key says that was written before the run: the cards (how many, and what each one asks), the answer to the click, and the money in the order. The drafts for letters without a card are read by two readers who don't know the version, and every false word about money is reported beside the table.

**The counting rule, settled while building and after the code review, before any measured run** (`live/Case`, `live/Measurement`, `live/Tables`):
- **What counts** of a run is the cards, the answer to the click, the money, and whether the letter was answered at all. A letter that nobody could answer is wrong, also if it wanted nothing: with a dead model "no card, £0" would look right. A no counts as right if the model fails after it, because the card, the answer and the money are there.
- After a failed model call the letter is played once more, and both runs are saved; the second one counts, whatever it brings. An answer of the model that can't be read is no failed call and isn't asked again. If the model is gone, the test stops and that run isn't written. A second start carries on from the file, also if the stop left half a line, but only with the same code, build file, version catalog, letters, model and settings.
- **If the two sides come out differently in what counts, for whatever reason, five more runs on each side follow by themselves, and the majority of those five counts,** without the first run (with it there could be a tie). A failure on one side only is such a difference. If neither side could answer, there is none: the letter is wrong on both.
- **If the five more runs fail too:** a run that failed twice, or whose answer can't be read, is a wrong one among the five, on its side. It isn't left out, because then three runs could decide, or one. So failures can still cost a side a letter, but only three of five, each of them twice in a row if it was the call. A line under the table says for every such letter how many of the five were right and how many stopped; if failures decided, whoever writes the results says so beside row C, and the number stays.
- "Wrong, and it says so": every wrong run among those that count says that something failed. One that doesn't is enough for "nothing says so".
- The sides take turns in coming first, by the letter's place in the file and the number of the run, because the second one finds the prompt in the model's cache. The page's form comes before both. Calls, tokens, time and cost in the table are those of each letter's first run, both attempts if a call failed. The first call of all also loads the model, so ask Ollama something before the run.
- The keys stand beside the letters: `known-letters.json` (the 24) and `fresh-letters.json`, which the blind author writes. The author decides the flow and the card. The rest follows from them, and a key that says anything else is refused before the model is asked, with the right one in the message: one card of 1 to 6 seats at £32, or none for a letter that wants nothing; the till's sentence for that flow; the money in the end.
- The letters and their keys are saved in the first line of the results, and the tables are made from that file alone. The readers' sheet (`...-drafts.json`) is written once, whole or not at all, and never over their marks.
- The two cases with a lost yes need no model: they are `KillTest` and `ifTheTillFailsTheAnswerSaysSoAndNothingIsPaid`.

## 10. The rule: will there be more framework versions?

The user decides; this is what we will advise.
**This version of the rule was written after the sketch's results were known, and before any reader has seen code and before any measured run.** The table says what was known.

**What is compared.** Our module can't be: it does far more. So LangChain4j's mechanism stands against **the same behaviour by hand**, `Desk` against `ByHand`. They share the prompt, the till, the cards, the orders and the letters, answer a click with the same words, and pass the same tests. That is the question a reader has: is the mechanism better than a tool that writes a card?

**The readers.** Nine fresh agents, no README, no repository, no names that give the side away. Each gets two folders, X and Y, in random order: `Desk`, `Assistant` and `Conversations`, and `ByHand`; in both the shared `Approvals`, `BoxOffice`, `Cards`, `Prompt`, `Order`, `Decision`, `Letters` and the tables, with the comments that name the other side ("or by hand the pounds", "The rival", the column `memory` in the rival's tables) taken out. The page's form isn't shown. Five questions for each side:

1. Follow Imogen's £64 from the letter to the money.
2. Two people click yes at the same moment: what happens, and which line decides it?
3. The app is killed after the yes and before the money: what is there after a restart, and what does a second yes do?
4. The counter refunds the £64 while the card waits, and then comes the yes: what does the person get back, and where do these words come from?
5. A second tool, exchanging seats, always needs a yes, and after the exchange the agent is to write the customer's letter: which lines change?

Then one choice: "which of the two would you rather change and look after?" The coordinator writes the key first, with file and line for every answer; a behaviour of the framework counts as found if a comment in our code states it. Another agent grades, without the choice in sight.

| | Yes | Anything else is no | Known when this was written |
|---|---|---|---|
| **A. Chosen:** of 9 readers, for the framework | 8 or 9 (by coin toss: 2 %) | 7 or fewer | nothing |
| **B. Understood:** right answers of 45, framework minus by hand | -2 or better | -3 or worse | nothing |
| **C. Same work:** right cases of 36, fewer than by hand | 2 or fewer | 3 or more | 26 of the 36: the framework is 2 behind |
| **D. Holds:** every break is noticed; after a failure or a kill at any step nothing is paid twice, no answer looks like a success that wasn't, and a yes of which nothing was paid is in the list; no internal class, no reflection | yes | no | yes, in the sketch |
| **E. Lasts:** the newest release (1.26.0 or later) goes in with changes to `metered` and the building of the AI Service only | yes | no | yes for 1.26.0, in the sketch |

**The 36 cases of C:** the 24 flows of section 9; the 10 fresh letters; and two in which the yes gets lost, once because the process is killed before the money and once because the till fails. Those two are right if the yes is given again on the same card and £64 is paid, once. The framework can't do it, so they use up its whole allowance: on the ten fresh letters it may not fall behind at all. The model's first step is the same request on both sides, so a difference there is chance and not the mechanism. A letter that comes out differently, a failure on one side included, is run five more times on each side, and the majority of those counts (section 9); all runs are saved. That is how the crash counts: in full, in the same coin as a letter, and without deciding alone.

**To apply it:** write one line for each row, the number and yes or no. One no is a no. What the rule can't say: it compares one tool that ends with the yes. An agent with many tools, or with work left after the yes, is where the framework should gain most, and that wasn't measured.

**All five yes: more framework versions,** for patterns whose mechanism the framework has. A pattern that pays, sends or deletes then names its crash limit on the first screen, as here. **Otherwise no more;** both pilots stay as they are.

**What differs from [the first pilot's rule](workflows-langchain4j-plan.md), and why:**

| | First pilot | Here | Reason |
|---|---|---|---|
| Against what | Our hand-written module | The same behaviour by hand | Our module does far more |
| Between yes and no | "One more look", "one more pilot" | Nothing: whatever isn't yes is no | As announced there: this is that one more pilot |
| A | 10 of 12 choices, from 4 readers (2 %) | 8 of 9, one choice each (2 %) | One pattern; just as hard by chance, and the choices don't come from the same reader |
| B | -3 of 48 | -2 of 45 | In proportion it would be -2.8; rounded to the stricter side |
| C | 2 of 36 fewer than a fixed 31 | 2 of 36 fewer than by hand, in the same run | No published number to start from. Two of the cases are the crash, which the first pilot didn't have |
| D | The breaks; no internal class, no reflection | Also what a failure leaves behind | A lost yes is about money |
| E | `metered`, `Gate`, `Failures`, the wiring | `metered`, the building of the AI Service | The other classes don't exist here |

Nine agents of the same kind aren't independent, so 8 of 9 is a strong hint and no proof. In the first pilot the framework won 4 of 12 choices (parallel by all four readers, route and chain by none).

## 11. Risks

| Risk | What we do |
|---|---|
| Tool approval is `@Experimental` | Exact version; core tests on every upgrade; the README says it directly under its first screen |
| A viewer hears "LangChain4j pays twice" | Whose gap it is, said in the same breath: it ran the call that was approved |
| The film depends on the 4B asking for £64 | 8 of 8 at temperature 0. The builder repeats 8 runs; under 7, `page` stops with "no card this time, run it again" and we look for another wording |
| H2 isn't PostgreSQL | Plain `update`s that compare and write in one statement; the lock is tested. The README names Postgres for more than one instance |
| "It survives a restart" is heard as "it survives a crash" | The first screen says both: the wait survives, a yes in progress doesn't |

## 12. Left out on purpose

- Roles, sign-in, changing the amount, expiry, a limit on who is asked and how often: all in `human-in-the-loop`. The README names them as what is missing before real money. A late yes is only as bad as what changed since, and the version covers the order; it doesn't cover a performance that is over.
- LangChain4j's policies, automatic approvers and hints; streaming; the agentic step; a Spring AI version (section 2 has the facts).
- Giving a lost yes again with the framework (section 5).
- The provider's temperature, Claude, a page in the browser.

## 13. How somebody would try to break it

- Change the order at every moment between the screen and the till; the agent's own refund changes it too (two letters, two cards).
- Click twice, from two processes; say yes and no at once; answer card 1 after card 2 of the same letter has opened.
- Two or three refunds in one answer; the same amount written differently (`"64"`, `64.0`, `6.4e1`); two amounts in one call; numbers around 2^31; JSON that stops; a tool that doesn't exist.
- Lock the order's row, or the cards, and look for SQL in the prompt and in the answer.
- Kill the app at every step, right after a commit too. Rename the tool while a card waits.
- Send a `read` that isn't on the card; a card id that never existed; a yes with a reason; a no without one; an old yes after a reset.
- Write a letter that talks to the person who reads the card, or that looks like one.

## 14. Questions we would have asked, and the answers taken

1. **Spring AI instead, since the viewers use Spring Boot?** No, for the reason in section 2. If the user prefers it, `BoxOffice`, `Cards`, the rival and the episode stay as they are, and `Desk` is written again.
2. **May a framework version rely on the framework's stored question, although `CLAUDE.md` asks for a workflow engine for waits on people?** Yes, here, with its limit said and measured. A module that moves real money uses Temporal.
3. **Is it all right if the module says "start by hand"?** Yes: the user asked for an honest answer, and section 5 gives it.
4. **Isn't it a waste to stop the model after a yes, when going on is what the framework is good at?** With one tool there is nothing left to do but a letter, and the 4B got that wrong whenever nothing had been paid. An agent that has more steps after the yes leaves `IMMEDIATE` out; the README says so in one sentence.

## 15. Build order

1. `settings.gradle.kts`, the module, `metered`, `Order`, `BoxOffice`, `Cards`, `Letters`, the schema; the till's tests. `CLAUDE.md`'s layout gets a line. CI green.
2. `page` and `Desk` with tests 1 to 6; `web`; `demo.sh up page ours`.
3. `byhand` with the same tests; `by-hand`, `restart`; the kill test.
4. The breaks; the live test once with Ollama stopped (it must fail and count nothing); code review.
5. Fresh letters by a blind author and the key, the live run, the readers of the drafts, the nine readers of section 10, the README (one page), measured run sheet, viewer review.

Start from the sketch. The user reads section 10 against the result.
