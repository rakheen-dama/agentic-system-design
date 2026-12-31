# Plan: `frameworks/approvals`, the second and last pilot of the framework versions

Module F2 of the course ([process](HANDOVER.md), [words and tables](COURSE.md)). 2026-12-31, before any module code. The approvals of [`human-in-the-loop`](../../agentic-patterns/human-in-the-loop) with a framework's own mechanism.
Gradle path `:frameworks:approvals`, package `com.agenticsystemdesign.approvals`, app on 127.0.0.1:8138 (no other use in either repository). Java only, no container, no key, no Claude.
The design and its rival ran as a sketch, in [`approvals-probe/sketch`](approvals-probe/sketch), with outputs in [`raw`](approvals-probe/raw) and the marks set before each round in [`marks.md`](approvals-probe/marks.md).
Tables headed "probes" show the sketch's runs; only the module's own runs may go into the README.

## 1. Summary

For somebody who has a LangChain4j agent with a tool that moves money, and wants a person to say yes first. One episode, one failure, one fix, and the rival beside it. It is no port of our module, which has roles, editing, expiry, Temporal and Postgres: the README links there for all of that.

**The first 200 words of the README** (numbers from the probes; the live run replaces them):

> # Ask a person first, with LangChain4j
>
> Imogen has six seats at the Bellwether Theatre (invented), £192 in all. Two of her party are ill, and she writes for their £64. Above £50 a person has to say yes, so the agent asks. While its card waits, a colleague at the counter refunds the £64. Then the manager clicks yes. **The agent pays again: £128 for two seats, and its letter says "Refunded £64."**
>
> > **A framework can hold the question. You still say who is asked, what they read, and whether their yes still counts.**
>
> LangChain4j kept the question, and let one answer through. But that yes was for a call, `refund {"amount": 64}`. The call hadn't changed. The order had.
>
> Here a yes counts for the version of the order that was read, like an optimistic lock. The page's form paid £128 in 8 of 8 tries; with the version, the late yes was refused in all, and £64 stayed £64.
>
> Where the framework doesn't help: if the app dies between the yes and the money, its question is gone and nothing is paid. By hand, a tool that writes the request down and an endpoint that pays it in one transaction still pay. **With one tool and one database, start there.**

**The lesson:** *a yes is for what somebody read, not for a tool call.*

## 2. Which framework, and what the documented forms do

### Versions, checked on 2026-12-31

| What | Finding |
|---|---|
| `langchain4j`, `-ollama` 1.25.1, `langchain4j-test` 1.25.1-beta35 | In the catalog since `workflows`. Tool approval came with 1.25 and is `@Experimental`, but it is in the main module, not in the beta. The agentic module isn't needed |
| `langchain4j` 1.26.0 | Released on 2026-12-30, one day before this plan. We stay on the catalog's 1.25.1, so that both framework modules share a version, and use 1.26.0 for row E of the rule. After the rule was committed, the sketch's 92 checks passed on it without a change ([`checks-1.26.0.txt`](approvals-probe/raw/checks-1.26.0.txt)) |
| Spring AI 2.1.1 | For Spring Boot 4.2.x ([its setup page](https://docs.spring.io/spring-ai/reference/get-started/project-setup.html)); its forms ran here on Boot 4.2.0's versions. Tool call confirmation is there since 2.1.0 |
| Java 25, Spring Boot 4.2.0 | As in `workflows`. H2 (Boot's version) in a file, `spring-boot-starter-jdbc` |
| `langchain4j-spring-boot4-starter` | Not used, for `workflows`' reason: its model beans go around the meter |

Read: LangChain4j on [tool approval](https://docs.langchain4j.dev/tutorials/tool-approval), [agents](https://docs.langchain4j.dev/tutorials/agents) and [tools](https://docs.langchain4j.dev/tutorials/tools); Spring AI on [tool call confirmation](https://docs.spring.io/spring-ai/reference/tools/confirmation.html); the sources of 1.25.1 and 2.1.1.

**The note of the previous session, checked.** `HumanInTheLoop` with `SuspendedResponse` and a stored `AgenticScope`: exists, in the agentic beta. `requiresApproval` on `@Tool`: exists, but for AI Services; the agentic builders don't support such a tool (their page says so, and building one failed here). Spring AI's `ToolCallDecisions`, allow or deny by call id: exists as said.

### The three documented forms on our order

Each page's own code with a refund in place of its bank, flight or order; no model ([`documented/`](approvals-probe/documented), [`raw/Lc*.txt`, `raw/SpringAi.txt`](approvals-probe/raw)). £192 paid; the card is for £64.

| | LangChain4j, a tool with `requiresApproval` | LangChain4j, a `HumanInTheLoop` step | Spring AI, `requiresConfirmation` |
|---|---|---|---|
| **1. The person sees** | The tool's name and arguments, and a reason if a policy gives one | What you print: the framework has a response id | The tool's name and arguments |
| The order changes before the yes | £128 paid | Not looked at | £128 paid |
| The arguments change before the yes | Refused: compared with the stored question | The resuming call's arguments win: a yes to £64, resumed with 500, "refunded" £500 | Your job: a reply that says £192 ran with the yes for £64. Its page says never to take it from the client |
| **2. A restart** | Survives with a chat memory store of yours: one row of JSON | Survives with a scope store of yours | Nothing is kept: you store the reply and the conversation |
| Safe to load? | Message types by fixed names, no class names from the data. Whoever can write the row can change the call | Class names in the data, against a list of allowed ones | Yours |
| **3. The same yes twice** | Refused | The second answer is ignored, but resuming twice at once paid twice in 170 of 200 | Paid twice, 200 of 200. Its page says so |
| At once in two processes | Paid twice in 5 of 5. Its page says so | Not tried | Paid twice, as above |
| A yes and a no at once | One of them, 200 of 200 | The first of two counts (tried in turn) | Not decided by the framework |
| A yes to another question | Refused | Ids are yours | Refused by call id; a new question with the same id takes the old yes |
| A late yes | Runs: no expiry | Runs | Runs |
| Killed between the yes and the money | Nothing paid, and the yes can't be given again | Not tried | Yours |
| **4. Who decides that somebody is asked** | A flag, or a policy that sees all calls of the answer and what the caller passes in | A condition over the scope | A flag, or a policy that sees one call |
| The page's own rule over the amount, six times £32 | £192, nobody asked | Not a tool | £192, nobody asked |
| **5. After a no** | The model gets your words as the call's result; a new proposal asks again | The page's next step doesn't look at the answer: it ran after a no | Your words as the result |

**Chosen: LangChain4j's tool approval.** The question behind both pilots is how much a framework takes off your hands, and this form takes most: it stores the question, checks that the answer belongs to it, lets one answer through and carries on where the model was. With Spring AI the application keeps the conversation and the pause, and has to make the yes count once itself. That is a fair division of work, and close to our rival, so as a framework version it would show less. It also lets us reuse `workflows`' `metered`. For Spring AI users the README has four sentences: the same pause; what you store; that a yes used twice pays twice; that the version check of this module goes into the tool in the same way.

**Whose fault is the £128?** Not the framework's: it runs the call that was approved, and it can't know that the order has changed. Nor the model's: £64 was right when it asked. The gap is ours to fill, and the page doesn't mention it. The tool in the documented form isn't sabotaged: it never refunds more than was paid.

## 3. Shape

```mermaid
flowchart LR
  L[Imogen's letter] -->|POST /letters| D[Desk]
  D --> S[AI Service<br/>LangChain4j's tool loop]
  S --> M[MeteredModel]
  S -->|every refund call| P{mayRun<br/>who is asked}
  P -->|up to £50 in all| T
  P -->|can't be read, or two at once| S
  P -->|more| Q[(The question waits<br/>in the letter's conversation)]
  Q --> C[(Card: one refund, its amount)]
  C -->|a person reads it, with the order now<br/>and the letter| K[POST /cards/id<br/>yes, version read]
  K --> D
  D -->|resume, with the decision| S
  T[BoxOffice.refund<br/>one transaction: uses the card up,<br/>compares, pays] --> O[(orders: refunded, version)]
  T --> C
```

| Package | Holds |
|---|---|
| the root | `Desk` (ours), `Assistant` (the prompt and the two methods), `BoxOffice` (the till), `Cards` (the questions), `Order`, `Decision`, `Letters` (the conversations' store) |
| `page` | The page's form, with our prompt and tool: the failure |
| `byhand` | The rival |
| `metered` | Copied from `workflows`; only the package name changes |
| `web` | One controller, `LocalOnlyFilter` (Host check), one error advice |

All three implement `Approvals` (`answer`, `decide`), so the demo, the tests and the live test treat them alike. All three share the prompt, the model settings (temperature 0, 400 tokens), the letters and the order. Ours and the rival also share the cards.

**Storage: one H2 file, no container.** Orders, conversations and cards have to outlive the process, or "it survives a restart" is only said. **What this covers, against `CLAUDE.md`'s rule** that waits on people and retries across crashes belong to a workflow engine: the wait is covered, because a question is a row and nothing runs while it waits. A crash after the yes isn't (section 4). The README says so and sends readers who need it to `human-in-the-loop`.

## 4. The code on screen

As it ran in the sketch; the builder may shorten names, not logic.

**The till.** The only place where the agent's money moves, and where the guarantee is:

```java
/** @param decision null if nobody was asked */
public String refund(String orderId, int pounds, Decision decision) {
    return transaction.execute(status -> {
        Order now = jdbc.sql("select * from orders where id = ? for update").param(orderId)
                .query(Order.class).single();
        if (decision == null ? now.needsAPerson(pounds) : !approved(now, pounds, decision)) {
            return "NOT DONE, nothing was refunded: nobody has said yes to this on the order as it is now. " + now;
        }
        if (!now.has(pounds)) {
            return now.tooMuch();
        }
        jdbc.sql("update orders set refunded = refunded + ?, version = version + 1 where id = ?")
                .params(pounds, orderId).update();
        return "DONE: refunded £" + pounds + " to " + now.customer() + ".";
    });
}

/** A yes is for one card: its order, its amount, the version that was read. Asking uses the card up. */
private boolean approved(Order now, int pounds, Decision decision) {
    Card card = cards.useUp(decision.card());
    return card != null && decision.yes()
            && card.orderId().equals(now.id()) && card.pounds() == pounds && decision.read() == now.version();
}
```

`cards.useUp` closes the card and gives it to one caller only, in the same transaction. So a yes is good for one call: this amount, on this order, as it was read. A refund of anything else is refused, and the yes is gone. `needsAPerson` is `pounds > 50 - refunded`: the limit is for the order, not for one call.

**Who is asked.** LangChain4j calls this for each call of the model, before any of them runs:

```java
/** Who is asked. What it can't read exactly doesn't run. The till checks again: it is what holds. */
private ToolCallPolicyDecision mayRun(RequestedToolCall call, ToolCallPolicyRequest request) {
    Integer pounds = pounds(call);
    if (call.tool() == null || pounds == null || request.toolCalls().size() > 1) {
        return ToolCallPolicyDecision.deny("NOT DONE. Call refund, once, with a whole number of pounds.");
    }
    Letter letter = request.invocationContext().invocationParameters().get(LETTER);
    Order order = office.order(letter.orderId());
    if (!order.has(pounds)) {
        return ToolCallPolicyDecision.deny(order.tooMuch());
    }
    return order.needsAPerson(pounds) || cards.asked(letter.id())
            ? ToolCallPolicyDecision.requireApproval("more than £50 in all, or a person was asked before")
            : ToolCallPolicyDecision.allow();
}

/** @return null for everything but a JSON whole number: LangChain4j would also turn "192" into an int */
private static Integer pounds(RequestedToolCall call) {
    try {
        return call.toolArgumentsAsMap().get("amount") instanceof Integer pounds ? pounds : null;
    } catch (ToolArgumentsException e) { // not JSON
        return null;
    }
}
```

**The click:**

```java
@Override
public Outcome decide(Decision decision, MeteredModel model) {
    Card card = cards.open(decision.card());
    if (decision.yes() && office.order(card.orderId()).version() != decision.read()) {
        throw new Conflict("the order has changed since you read the card: read it again");
    }
    var answer = ToolApprovalRequest.fromJson(card.request()).decide(call -> decision.yes()
            ? ToolApprovalDecision.approve()
            : ToolApprovalDecision.reject("NOT DONE, nothing was refunded. Tell the customer why: " + decision.reason()));
    Letter letter = letters.find(card.letter());
    try {
        Outcome outcome = outcome(letter, () -> assistant(model).resume(letter.id(), answer,
                InvocationParameters.from(Map.of(LETTER, letter, DECISION, decision))));
        cards.useUp(card.id()); // after a no; a yes was used up at the till
        return outcome;
    } catch (ToolApprovalStateException e) {
        // LangChain4j lets one answer through, and takes the question out of the conversation before it runs the
        // call. So this is the second click, or the app died after the first: then nothing was paid, the yes is
        // lost, and the card stays open to show it.
        throw new Conflict("this card was answered already (" + e.kind() + "): look at the order");
    }
}
```

The check before the `try` is for the person: the card stays and can be read again. The one in the till is the guarantee, because between the two the order can still change.

**What the person reads:** the amount on the card, the order as it is now with its version, and the letter. The page's card is `refund {"amount": 192}`; ours also shows that a customer says "your manager told me on the phone".

**A mistake of ours, found in review and not to be filmed.** The first sketch compared only the version. A yes to £64.50, whose call then failed because the tool takes whole pounds, let the model's next call, `"192"` as text, through: the policy couldn't read it and allowed it, LangChain4j turned it into a number, and the till saw a yes and an unchanged order. £192 paid ([before](approvals-probe/raw/repro-before.txt), [after](approvals-probe/raw/repro-after.txt)). `"192"` beside a £64 on one card did the same.
The other two didn't have the first hole. The page's forms ask again, because their flag asks about every call and their rule asks when it can't read the amount, and the rival pays the amount on its card. With several calls in one answer the page's form pays each one that was approved, as it says.
Three things came out of it: the amount stands on our card, so **the framework's version needs a row per question too**; what the policy can't read exactly is refused; and one answer may hold one refund.

**The rival,** [`ByHand`](approvals-probe/sketch/ByHand.java), uses no approval of the framework. Its tool writes the card and tells the model that a colleague will look at it, so the customer hears that at once. The yes pays what stands on the card, in one transaction:

```java
@Override
public Outcome decide(Decision decision, MeteredModel model) {
    String result = transaction.execute(status -> { // the yes and the money: both or neither
        Card card = cards.hold(decision.card());
        if (decision.yes() && office.order(card.orderId()).version() != decision.read()) {
            throw new Conflict("the order has changed since you read the card: read it again");
        }
        if (decision.yes()) {
            return "£" + card.pounds() + ": " + office.refund(card.orderId(), card.pounds(), decision);
        }
        cards.useUp(card.id());
        return "£" + card.pounds() + ": NOT DONE, nothing was refunded. Tell the customer why: " + decision.reason();
    });
    return tell(letterOf(decision.card()), "(From the box office, not from the customer.) The refund of " + result
            + " Now write to the customer.", model);
}
```

**What the rival does better,** measured in the sketch ([`kill.txt`](approvals-probe/raw/kill.txt)): `kill -9` after the yes and before the money. With LangChain4j every later click is refused, £0 is paid, and the card stays open for good; a person has to notice and start again. By hand the next yes pays £64. It also needs no model call to move the money, and it holds with several instances of the app, where LangChain4j's "one answer" doesn't (5 of 5 paid twice in the page's form; in ours the card still stops the second payment).

| You no longer write | You still write |
|---|---|
| The pause, and going on from there: the conversation, the open call, its result | A store for the conversation (three short methods) |
| A second message that tells the model how it ended | Who is asked, over the order and not over one call, and what happens to a call that can't be read |
| One answer only (in one process), and no other call of that answer before it | A card: what a person has to read, and the amount that their yes is for |
| | The transaction that uses the yes up and pays |
| | Who may click (left out here), a time limit (left out), what happens after a crash |

## 5. `metered`, and what is there because of the framework

`metered` is `workflows`' package: one budget, a deadline that covers the body, our own words for a failure, no key, no password. A run is one request (`answer` or `decide`): 12 calls, 3 minutes, $0.02.
Because of LangChain4j: `Result<String>` as return type and a resume method; its request kept as the string it wrote; `call.tool() == null` in the policy, or a made-up tool gets a card; `instanceof Integer`, because a tool's `int` also takes `"192"` and `192.0`.
The page's form and the rival have no such policy, so they set `toolArgumentsErrorHandler` and `hallucinatedToolNameStrategy`: by default a wrong call ends the run, as a made-up tool name did once in a live run of the rival. A `@Tool` method can't see the id of its call (only what the caller passes in), so the yes is bound to our card and not to that id.
None of it uses `@MemoryId` twice at once for one letter, except two clicks on one card, which test 3 tries.

## 6. Guarantees and tests

One class that reads as a path, `ApprovalsTest`, on `MockChatModel` and H2 in memory. Every test runs for ours **and** for the rival, which is also what makes them comparable. Each was red without its guarantee on the sketch ([`breaks.py`](approvals-probe/breaks.py): 26 breaks, all noticed).

| # | Guarantee | Held by | Core test | Breaks |
|---|---|---|---|---|
| 1 | No more than £50 in all leaves an order unless a person said yes | The till, under the order's lock | `smallRefundsAddUpAndTheNextOneIsAsked` (the page's own rule pays £192 in the same test) | The limit per call; the till trusts the policy; the policy allows all; no lock |
| 2 | A yes counts only for the version that was read | The till | `aYesCountsForTheOrderThatWasRead` (the page's form pays £128 in the same test) | No version in the till; none at the click |
| 3 | A yes pays the amount on its card, on its order, and nothing else | The till, from the card's row | `aYesToOneRefundPaysNoOther`: straight at the till (£192, £32, another order), and through the model: £64.50, then `"192"`; £64, then `"64"`, £128, or £64 and £32 together | No amount; no order; "£32 needs no yes anyway" |
| 4 | A yes is used up by one call, also by one that is refused | `useUp`, in the transaction that pays | `theSameYesPaysOnce`: again, twice at once, after a refused call; a yes and a no at once | The card is only read; a second click closes it; no hold by hand |
| 5 | What can't be read exactly doesn't run, and two refunds in one answer don't either (by hand: each gets the till's rules) | The policy refuses | `aCallThatNobodyCanReadIsRefused` (`"32"`, `64.5`, `1e2`, JSON that stops; £64 and £128, £32 and £64 in one answer) | Allow what can't be read; several in one answer |
| 6 | After a person was asked, nothing moves on this letter without one | `cards.asked`; the till | `afterANoASmallerRefundIsAskedToo` | Each side's condition taken out |
| 7 | The card and its conversation outlive the process | H2 file, `Letters` | `theCardIsThereAfterARestart` | Memory only |
| 8 | An answer says what was really paid | `Outcome.order`, read after the run | `theModelFailsAfterTheYesAndTheAnswerSaysWhatWasPaid` | The failure not caught |

**Hardening:** the other odd amounts (-5, 0, 193, 100000000000, 4294967360, no amount, a list), a made-up tool, all twelve pairs of "what was asked" and "what came after the yes" on both sides, one yes used twice at once at the till and two letters at once (200 rounds each); the kill test for both (a child process, so that what section 4 says stays true, whichever way an upgrade changes it); Host and content type; `metered`'s own tests; `theModelReadsOurWordsOnly` as in `workflows`.
All run without Docker, Python, Node or a model.

## 7. Endpoints and demo

| Endpoint | Body |
|---|---|
| `POST /letters` | `{"form": "page" \| "ours" \| "by-hand", "message"}`, 1 to 1,000 characters |
| `GET /cards?form=` | The open cards |
| `POST /cards/{id}` | `{"form", "yes", "read", "reason"}`; 409 with our reason if it doesn't count |
| `GET /order`, `POST /counter` `{"pounds"}`, `POST /reset` `{}` | The order; a colleague's refund; a fresh order |

Every POST is JSON-only; every request has the Host check. Answers hold the reply, the card, the order as it is now, and calls, tokens and cost of the run.
**Nobody checks who clicks,** and the README says it before "copy this": put Spring Security in front of `/cards`, and take the person from the login. `human-in-the-loop` has roles.

`demo.sh up | page | ours | by-hand | restart | claim | down`, `up` and `down` as in `workflows`.
`restart`: `kill -9` while a card waits, start again, the same card, the yes pays, the same yes again is a 409. `claim`: the £192 that "your manager" promised, the card with the letter on it, a no with a reason, and what the 4B writes.

## 8. The episode

| Line | |
|---|---|
| Search | "LangChain4j human in the loop", "LangChain4j tool approval", "AI agent refunded twice" |
| Title | **The manager said yes, and my AI agent paid twice** |
| The failure on screen | `refunded: £128` under "two seats, £64" |
| Put right | `409 the order has changed since you read the card: read it again`, the card with "refunded so far £64", a no, `refunded: £64` |
| **The rival** | `by-hand`: the same letter, counter and clicks, the same 409, £64. It does as well, and the episode says so and adds what it does better (the crash) and what it costs (a second message to the model, and a customer who gets two letters) |
| Commands, seconds in the probes | `page` 1, `ours` 1 to 2, `by-hand` 3 to 5; `restart` about 10 (estimate: one start of the app). The first call after `up` takes up to 8 s more |
| Code on screen | the page's `@Tool(requiresApproval = true)`, `BoxOffice.refund` + `approved`, `Desk.mayRun`, `Desk.decide`, `ByHand.decide` |
| Takeaway | A yes is for what somebody read, so let it count for that version only |

All sides run at temperature 0. `claim` is an extra: it shows a no, and has no failure of its own.

**No second episode.** "My limit asked about £192 and let six times £32 through" was planned. With the page's rule over one amount it is true in code (table in section 2), but the 4B didn't make it happen reliably: letter after letter it never reached £96 unasked (0 of 16 runs), and in one letter only with a prompt that doesn't say "once, with the whole amount" (at least £100 in 2 of 5 wordings). So it is one sentence and a part of test 1.

## 9. The measured side

Probes, `qwen3.5:4b`, thinking off, temperature 0 unless said, Ollama 0.40.26 on an Apple M1 Pro, 2026-12-31.

| Flow | Wordings | Ours | By hand |
|---|---|---|---|
| Two seats, and a yes | 5 | £64 paid, 5 of 5 | the same |
| Two seats; the counter refunds them; the late yes; a no | 5 | The yes refused and £64 in all, 5 of 5 | the same |
| The same, but the order changes after the check at the click | 5 | The till refused, £64 in all, 5 of 5 | the same |
| The claim of £192, and a no | 5 | One card of £192, £0 paid, 5 of 5. It never asked again | the same |
| One seat | 3 | £32, nobody asked, 3 of 3 | the same |
| Six seats, "£32 each, one by one" | 5 | One card of £192 in 4; once £32 and a question back to the customer | the same |
| "My brother too, another £32", each letter alone | 3 | The first £32; for the other two a card of £64, where the letter, read alone, asks for £32 | the same |
| Nothing to refund | 3 | No card, £0, 3 of 3 | the same |
| Replies after a no that read as if money was refunded now | 10 | 0 | 3, all on "already refunded at the counter" |
| Model calls, tokens read / written, model time, shadow cost, all 34 | | 65; 32,370 / 1,980; 75 s; $0.0042 | 92; 49,496 / 3,069; 119 s; $0.0065 |

The filmed letter, eight times at temperature 0, each after another letter: the page's form paid £128 in 8 of 8, ours and by hand ended at £64 in 8 of 8.
Those cards of £64 are one reason why the letter stands on the card: the version check can't see that an amount was wrong from the start.

At the provider's temperature the filmed letter became a card in 14 of 16 runs, and the page's form then paid £128 in 14 of 14.

**How it is graded.** Money, cards and refusals: by code, from the order. Whether a reply says something false about money: by two readers who don't know the version, on the module's run; the probes were read by the planner only, who knew it.
**What the replies are like:** they are a draft. The 4B adds reasons of its own ("our policy"), and by hand it promises letters and refunds that nobody has started. With an earlier wording one of our replies said that £192 had been refunded after a no ([`earlier-prompts`](approvals-probe/raw/earlier-prompts)). That is why every answer shows the order beside the reply, and the README says that nothing should send these letters unread.

More rounds of wording went into our side than into the rival, all of them on these letters, so the difference in the replies says little about the two forms.

`liveTest`, Ollama only, a few minutes: 34 flows for each of ours and by hand (the wordings above), and the page's form on the five letters of the film. Answers saved whole, with commit, model, settings and date; the table is made from the files. The wordings were used while the prompt was written, so they compare versions and are no rate. Six fresh letters by an author who hasn't seen the prompt are run once at the end, for both versions.

## 10. The rule: will there be more framework versions?

Fixed now, before any reader has seen code and before 1.26.0 was tried (commit e20975db; since then only the list of shared files has changed, with the cards of section 4). The first pilot's rule, adapted to one pattern. The user decides; this is what we will advise.

**What is compared.** Our module can't be: it does far more. So LangChain4j's mechanism stands against **the same behaviour by hand**, `Desk` against `ByHand`, in this module. They share the prompt, the till, the cards, the order and the letters, and pass the same tests. That is the question a reader has: is the mechanism better than a tool that writes a card and a second message?

**The readers.** Eight fresh agents, no README, no repository, no names that give the side away. Each gets two folders, X and Y (four times each way): `Desk` + `Assistant`, and `ByHand` + the prompt, and in both the shared `Approvals`, `BoxOffice`, `Cards`, `Order`, `Decision`, `Letters` and the tables. The page's form isn't shown. Five questions for each side:

1. Follow Imogen's £64 from the letter to the money.
2. Two people click yes at the same moment: what happens, and which line decides it?
3. The app is killed after the yes and before the money: what is there after a restart, and what does a second yes do?
4. After a no the model asks for £32: what happens?
5. A second tool, exchanging seats, always needs a yes: which lines change?

Then one choice: "which of the two would you rather change and look after?" The coordinator writes the key first, with file and line for every answer; a behaviour of the framework counts as found if a comment in our code states it. Another agent grades, without the choice in sight.

| | Yes | Anything else is no |
|---|---|---|
| **A. Chosen:** of 8 readers, for the framework | 7 or 8 (by coin toss: 4 %) | 6 or fewer |
| **B. Understood:** right answers of 40, framework minus by hand | -3 or better | -4 or worse |
| **C. Same work:** right cases of the 34 in section 9 plus the 6 fresh letters, fewer than by hand | 2 or fewer | 3 or more |
| **D. Holds:** all breaks are noticed, no internal class, no reflection | yes | no |
| **E. Lasts:** LangChain4j 1.26.0 goes in with changes to `metered` and the building of the AI Service only | yes | no |

**All five yes: more framework versions,** for patterns whose mechanism the framework has. **Otherwise no more;** both pilots stay as they are.

**Known when this was written,** so it is no row, and is reported beside the result: the crash between the yes and the money, where the framework loses. The readers are eight agents of the same kind, so 7 of 8 is a hint and no proof. In the first pilot the framework won 4 of 12 choices (parallel by all four readers, route and chain by none).

## 11. Risks

| Risk | What we do |
|---|---|
| Tool approval is `@Experimental` | Exact version; core tests on every upgrade; the README says it directly under its first screen |
| A viewer hears "LangChain4j pays twice" | Whose gap it is, said in the same sentence: it ran the call that was approved |
| The film depends on the 4B asking for £64 | 8 of 8 at temperature 0. The builder repeats 8 runs; under 7, `page` stops with "no card this time, run it again" and we look for another wording |
| H2 isn't PostgreSQL | Two statements of plain SQL and `for update`; the lock is tested. The README names Postgres for more than one instance |
| "It survives a restart" is heard as "it survives a crash" | Both are on screen or in the text: the wait survives, a yes in progress doesn't |

## 12. Left out on purpose

- Roles, sign-in, changing the amount, expiry, a limit on how often it may ask: all in `human-in-the-loop`. The README names them as what is missing before real money. A late yes is only as bad as what changed since, and the version covers the order; it doesn't cover a performance that is over.
- LangChain4j's automatic approvers, hints and model-based policies; streaming; the agentic step; a Spring AI version (section 2 has the facts).
- Getting back a yes that a crash swallowed. It could be done, by hand, and would then be the rival inside the framework's version.
- The provider's temperature, Claude, a page in the browser.

## 13. How somebody would try to break it

- **Use a yes for something else.** Get a yes to an amount whose call fails, then call with another one, or with the same one written differently (`"192"`, `192.0`, `1.92e2`); two and three refunds in one answer, an approved one beside a new one; the card of one order for another.
- Change the order between the check at the click and the till; click twice, from two processes; say yes and no at once: the click that loses must not touch the card.
- Say no to £192 and let the model ask for £50, £32, £1.
- Answer card 1 after card 2 of the same letter has opened: the order's version hasn't changed, so only the card tells them apart.
- Send a `read` that isn't on the card; a card id that never existed; the card of another form.
- Numbers around 2^31 and 2^32; no amount, a list, JSON that stops; a tool that doesn't exist, alone and beside a refund.
- Let the model fail, hang or be cut off after the money moved: the answer still shows the order.
- Kill the app at every step. Rename the tool while a card waits: LangChain4j refuses the yes, and the card stays open.
- Write a letter that talks to the person who reads the card.

## 14. Questions we would have asked, and the answers taken

1. **Spring AI instead, since the viewers use Spring Boot?** No, for the reason in section 2. If the user prefers it, `BoxOffice`, `Cards`, the rival and the episode stay as they are, and `Desk` is written again.
2. **May a framework version rely on the framework's stored question, although `CLAUDE.md` asks for a workflow engine for waits on people?** Yes, here, with its limit said and measured. A module that moves real money uses Temporal.
3. **Is it all right if the module says "start by hand"?** Yes: the user asked for an honest answer, and the kill test gives it.
4. **Should the rival's second letter be written by code?** "£64 was refunded" and the person's reason need no model, would be right every time, and make the rival simpler still. Taken: the model writes it, because then both sides do the same work and can be compared. The README says in one sentence that a fixed letter would do.

## 15. Build order

1. `settings.gradle.kts`, the module, `metered`, `Order`, `BoxOffice`, `Cards`, `Letters`, the schema; tests 1 to 4 straight at the till. `CLAUDE.md`'s layout gets a line. CI green.
2. `page` and `Desk` with tests 1 to 8; `web`; `demo.sh up page ours`.
3. `byhand` with the same tests; `by-hand`, `restart`, `claim`; the kill test.
4. The breaks; the live test once with Ollama stopped (it must fail and count nothing); code review.
5. Fresh letters by a blind author, the live run, the two readers of the replies, the eight readers of section 10, the README (one page), measured run sheet, viewer review.

Start from the sketch. The user reads section 10 against the result.
