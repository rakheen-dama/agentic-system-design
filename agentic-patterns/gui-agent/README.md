# GUI agent: a press counts only for what the agent was shown

Applegarth Meals is a small charity that delivers lunches. Its round lives in a web application with no API: a live list
of tomorrow's orders, each row with the same "Cancel" button. Mrs Okafor is in hospital, and the coordinator asks the
agent to cancel her meal. The agent finds her row and, because a cancellation can't be undone, shows a card. While the
coordinator reads it, a colleague takes an order by phone, the list moves down one row, and the coordinator clicks
"approve". **Without the pattern, Mr Novak loses his lunch, and the agent looks at the page and reports that Mrs
Okafor's meal has been cancelled.**

A **GUI agent** works an application through its screen: it looks, presses something, and looks again. Between the look
and the press the page goes on living, so "press number 10" can mean something else by the time it is carried out. This
module binds a press to **what the agent was shown**, not to where it was:

> **A press is refused if what the agent was shown about this row, or the button itself, has changed since it chose.**
> A fresh page has to show the result before anyone says "done".

**What the pattern doesn't do.** It ties the press to what was *chosen*, not to what was *asked*. When the model picks the
wrong row, the guard presses the wrong row faithfully. That happened in **2 of 8** fresh wordings when this design was
reviewed, once with the demo's own sentence on a list with two Okafors. The card is where that gets caught: it shows
the day, the name and the dish of the row that would be pressed, and a person says yes or no.

## Component map

```mermaid
flowchart TD
  C[Coordinator's request] --> A[2 Agent loop<br/>Java]
  A --> G[Gateway<br/>budget, step cap, trace]
  A -->|press n| R{3 Site rules<br/>what is this control?}
  R -->|link| P[5 Safe press]
  R -->|listed button| H[4 Held press<br/>card for a person]
  R -->|anything else| A
  H -->|approved| P
  P -->|press n| D
  subgraph node [1 Driver: one process, one browser, one run]
    D[open, look, press] --> GU[Guard, in the page<br/>checks every event of the press]
    W[Wall<br/>proxy that forwards nothing]
  end
  GU --> S[(Demo site<br/>a live list)]
  D -.->|any other origin| W
  P -->|CHANGED: look again,<br/>find the same row| D
  P -->|PRESSED or UNKNOWN,<br/>never pressed again| PR[6 Proof<br/>load the page again:<br/>did this row change?]
  PR -->|yes| O[DONE<br/>written by code]
  PR -->|no| U[UNPROVEN<br/>a person checks]
```

| # | Component | Why it exists |
|---|---|---|
| 0 | Gateway and run (skeleton, as in `routing`) | Every model call is budgeted, step-capped and traced |
| 1 | Driver: look, guard, wall (`ts/`) | The only thing that touches the browser. One function in the page writes both the model's line and the line the guard compares at the press |
| 2 | Agent loop (`GuiAgent`) | One press at a time, only a number on the page the model was just shown |
| 3 | Site rules (`SiteRules`) | Links are free, a listed button asks a person, anything else is never pressed |
| 4 | Held press (`Approvals`) | One card allows at most one press, of the row on the card, on the day on the card |
| 5 | Safe press (`SafePress`) | Presses again only when nothing was delivered, and only the one row that reads the same |
| 6 | Proof (`Proof`) | "Done" only when a freshly loaded page shows that *this row* changed as expected |

## With and without the pattern

Same request, same model, same driver, same page, same approval, same phone order. `checks: false` changes two things and
no others: presses are plain Playwright clicks, and after the approved press the model reads the page and its sentence is
the report.

| | `checks: false` | the pattern |
|---|---|---|
| The agent | presses "Tomorrow", finds Mrs Okafor's row; the card says "Tomorrow's round: Tuesday 5 January 2027 ... 12:15 \| Mrs A. Okafor \| 14 Mill Lane \| Cottage pie" | the same |
| Meanwhile | `POST /demo/phone-order`: Ms Farrow, 11:40. The page picks it up within 250 ms; every later row moves down one | the same |
| Approved | Playwright clicks the very button that was seen. It is still there, visible, stable, enabled and in front. Its row now says Mr P. Novak | The guard stops the press: `CHANGED`. Java looks again, finds the one row that reads as on the card, and presses that |
| The report | The model reads the page and says Mrs Okafor's meal has been cancelled | `DONE`, with the row as a freshly loaded page shows it |
| The kitchen's list | **Mr Novak: Cancelled. Mrs Okafor: On the list** | Mrs Okafor: Cancelled. Nobody else |

**Nothing is faked.** The click is Playwright's own, with every check it has. The site reuses its rows because that is
what a list without keys does ([React](https://react.dev/learn/rendering-lists),
[Vue](https://vuejs.org/guide/essentials/list)). The baseline is a better driver than many: it holds on to the element,
where [WebArena's harness](https://github.com/web-arena-x/webarena/blob/main/browser_env/actions.py) clicks the old
position. And the gap doesn't need a person: the model takes one to two seconds per press, and the page asks for news
four times a second. The card only makes the gap long enough to show on cue.

## Guarantees, and what makes each one hold

| Guarantee | Mechanism | Test |
|---|---|---|
| A press is refused if what the agent was shown about this row, or the button itself, has changed since it chose | **One function makes both:** `identity()` in [`guard.ts`](ts/src/guard.ts) writes the line the model reads and the line the guard compares. The check runs *inside* the press: the guard hears each event first on `window` and again on the button itself, after the page's own capture listeners, and the click counts only there. A page runs one task at a time, so no timer, network answer or other task gets between the last check and the button's handler. [`PagePrompt`](src/main/java/com/agenticsystemdesign/guiagent/agent/PagePrompt.java) prints the four fields exactly as the driver sent them, the heading included: it prints the heading each element carries (the one its guard compares and its card quotes), and a new heading line if that changes partway through a look | driver `T1`, `T2`; [`aLinkIsPressedAndACancellationWaitsForAPerson`](src/test/java/com/agenticsystemdesign/guiagent/GuiAgentTest.java) |
| "Not pressed" is a fact, and a press that may have landed is never repeated | Every check that uses no mouse comes first; only a failure there is `NOT_PRESSED`. Once the mouse is used, only the guard can clear it: `CHANGED` means it heard the press and stopped it from the first event on. Everything else, an error and silence included, is `UNKNOWN`. So is a stopped press on a page that has reopened itself (`document.open()`): that takes the guard's listeners away, and a listener the new page adds before the next press would hear it first, so after it a page is never pressed twice. Java presses again only on `Verdict.nothingDelivered()` | driver `T5`; [`NodeBrowserTest`](src/hardeningTest/java/com/agenticsystemdesign/guiagent/browser/NodeBrowserTest.java) |
| The person's approval covers one row | The card and the press use the same `Element` (page heading, role, name, row). A moved row is accepted only if exactly one element reads the same. `Approvals.take` removes the card, so one decision wins | [`aRowThatMovedIsFoundAgainAndPressedOnce`, `aRowThatReadsDifferentlyIsNoLongerApproved`](src/test/java/com/agenticsystemdesign/guiagent/ApprovedPressTest.java), [`aCardAllowsOnePress`](src/test/java/com/agenticsystemdesign/guiagent/ApprovalsTest.java) |
| "Done" means the page shows it | `Proof` reloads the page and wants two things at once: no element reads as the one pressed, and one more row reads as expected than before the press. The model's sentence is `ANSWERED`, quoted as the agent's | [`itIsDoneOnlyWhenAFreshPageShowsThatThisRowChanged`](src/test/java/com/agenticsystemdesign/guiagent/ApprovedPressTest.java) |
| Nothing is pressed but a link and the one listed button | `SiteRules.of` returns `Free` for any link, whatever it says (right for this site; a destructive action elsewhere is often a link), `Ask` for "Cancel" in a row on the list, and `Never` for anything else, and the press is refused before the driver hears of it | [`aButtonNobodyListedIsNeverPressed`](src/test/java/com/agenticsystemdesign/guiagent/GuiAgentTest.java) |
| Only the allowed origin is reachable from the agent's pages | The browser's proxy for everything but the site's `host:port` is the [wall](ts/src/wall.ts), which forwards nothing. It sits below the page: redirects, frames, pop-ups, web sockets and service workers meet it too. WebRTC sends UDP, which no HTTP proxy carries, so Chromium is started with `--force-webrtc-ip-handling-policy=disable_non_proxied_udp`: WebRTC may use the proxy only, and a page that asks a STUN server outside gathers no candidate and reaches nothing | driver `T3`; [`aLinkToAnotherSiteIsRefusedAndTheAgentGoesBack`](src/test/java/com/agenticsystemdesign/guiagent/GuiAgentTest.java) |
| Nothing is left for the next run | One process per run holds one browser and one context; when its input closes it exits, also when the JVM dies | driver `T4` |

**What the guarantee doesn't cover, beside it.** Whatever the agent's view doesn't hold isn't compared, so a change there
doesn't stop the press. When the design was reviewed, pages that changed **outside what the agent was shown** got the
wrong press in **21 of 21** runs: text from CSS (`::before`, `::after`), a field's placeholder, a shadow tree, a `rowspan`
cell of the row above, a nested table, rows made of `div`s. Changes **in** the view (an icon's label, an SVG title, a menu
in a cell, a `select`, the heading) gave 0 wrong presses in 18. One wrong press is left on an honest page whose view didn't
change: **data newer than the display**, where the page's handler goes by position (10 of 10 wrong). No driver can see
that; the proof then says `UNPROVEN`, but not who was hit. Listeners on the button itself, added before the press, still
run between the last check and the handler. A page that acts on hover hears the mouse arrive before the press is
refused: the mouse's way onto the button (pointerover, pointerenter, mouseover, pointermove) isn't checked (measured in
review: `CHANGED`, and the page had heard the hover). And the price the other way: a row that changes while it waits (a
countdown, hover text) is refused, so the agent looks again and may never press.

### What Playwright prevents by itself, and what a row locator would

Playwright's [actionability checks](https://playwright.dev/docs/actionability) stop a press on something hidden, moving,
disabled or covered, and on an element that is gone; with element handles, a list that only *moves* its rows is safe.
They don't stop the same element with another meaning: nothing is wrong with the button. **A script that names the row in
a locator** (`getByRole('row', {name: /Okafor/}).getByRole('button', {name: 'Cancel'})`) doesn't have the demo's failure:
it cancels the right meal however the page renders. It was still wrong in 110 of 200 presses on a row that changes every
millisecond, because finding the row and clicking it are two steps. An agent's number has to be turned into such a
description by somebody: that is what the identity is, taken from the page at the look and not written by the model.

## Reading map

The lesson, in request-path order:

| Class | What to look for |
|---|---|
| [`ts/src/guard.ts`](ts/src/guard.ts) | `identity()`: the agent's view of one element and the guard's measure of it. `check`: every event of the press, twice, and the click counts only on the button |
| [`ts/src/driver.ts`](ts/src/driver.ts) | `press`: the order of its steps is the guarantee. Only a failure before the mouse is `NOT_PRESSED` |
| [`ts/src/wall.ts`](ts/src/wall.ts) | A proxy that forwards nothing, and remembers what it refused |
| [`browser/Verdict`](src/main/java/com/agenticsystemdesign/guiagent/browser/Verdict.java) | Four verdicts and the one question that matters: was nothing delivered? |
| [`browser/Look`](src/main/java/com/agenticsystemdesign/guiagent/browser/Look.java), [`Element`](src/main/java/com/agenticsystemdesign/guiagent/browser/Element.java) | `reads`: equal but for the number, heading included |
| [`agent/PagePrompt`](src/main/java/com/agenticsystemdesign/guiagent/agent/PagePrompt.java) | The page written down exactly as the driver sent it |
| [`agent/GuiAgent`](src/main/java/com/agenticsystemdesign/guiagent/agent/GuiAgent.java) | The loop, and what follows a decision on a card |
| [`agent/SiteRules`](src/main/java/com/agenticsystemdesign/guiagent/agent/SiteRules.java) | Free, ask, never: decided by code |
| [`agent/Approvals`](src/main/java/com/agenticsystemdesign/guiagent/agent/Approvals.java) | A card holds its live browser; `take` once |
| [`agent/SafePress`](src/main/java/com/agenticsystemdesign/guiagent/agent/SafePress.java) | Press again only on "nothing delivered", only the one row that reads the same |
| [`agent/Proof`](src/main/java/com/agenticsystemdesign/guiagent/agent/Proof.java) | A fresh page, this row gone, one more row as expected |

Plumbing: `gateway/` and `run/` (the skeleton from `routing`, unchanged), `browser/NodeBrowser` (the child process and
its time limits), `site/` (the fake charity site, a JDK `HttpServer` and [`round.html`](src/main/resources/site/round.html)),
`web/` (endpoints, the local-only filter) and `GuiConfig`.

## How each guarantee is made solid

**The guard.** "Check, then click" is a race however close the two are, because the click travels through the browser
while the page goes on. The guard has no gap to be quick in: the browser hands each event to the guard's listener and then
to the button in one task, and a page can't run another task in the middle of one. Its listeners are on `window` and on
the button, so the last check comes after the page's own capture listeners for the same event; a page that re-renders the
row in such a listener gets `UNKNOWN`, and its button never hears the click. Nothing disarms: a press that arrives after
the driver has given up is still checked.

**One function.** If the model's line and the guard's comparison were computed apart, they could disagree, and a change
the model was shown would pass the guard (or the other way round). Both come from `identity()` in the page, and Java only
prints what the driver sent.

**The verdicts.** Only two verdicts allow a second press, and both are said only when the driver knows: every check
before the mouse moved failed, or the guard stopped the press from its first event. "Nothing reached the page" means
no down, up or click: the mouse's way onto the button (pointerover, pointerenter, mouseover, pointermove) isn't checked, so a page that acts on hover isn't covered. A Playwright error, a replaced page (before or during the press), a dead or silent
driver: all `UNKNOWN`. After `UNKNOWN` every path ends in a fresh page or a person, never a second press.

**The card.** It holds the same `Element` the guard will compare, page heading included, so "Tuesday 5 January" is checked
too. If the row moved, code finds it again, but only if exactly one element reads the same: the person approved a row, not
a position, and code can recognise it without asking the model.

**The proof.** A page that has just been pressed may be behind the server; a freshly loaded one shows the server's list.
Counting rows matters: a meal cancelled, ordered again and cancelled again leaves an older "Cancelled" row that proves
nothing.

**The wall.** Playwright's `route()` sees a request once, and the browser follows redirects on its own; a web socket gets
past it too. A proxy below the page sees everything that goes out over HTTP.

**The web layer.** The agent itself browses pages, and the approval is the guarantee's last line. Every request whose
`Host` isn't the app's own loopback address is refused before any controller (a page reaching 127.0.0.1:8115 by DNS
rebinding sends its own host name), and every endpoint that changes something takes JSON only, so a form post from a page
elsewhere can't reach it without a CORS preflight nobody answers. The demo site takes a change only from its own page.

## Failure modes, and what handles each

| Failure | Shown by | Handled by |
|---|---|---|
| The list moves between the look and the press | demo `without`, `with` | 1: `CHANGED`; 5: the same row, found again |
| The row itself changed after the card (her meal is now soup) | demo `changed` | 5: no row reads as approved, nothing is pressed: `REFUSED` |
| The model chooses the wrong row (two people with one name) | the counts above | 4: the card names the row, and the person declines. Nothing in the code notices |
| Nobody can tell whether the press landed | driver `T5`, `NodeBrowserTest` | 1: `UNKNOWN`; 5: not pressed again; 6: a fresh page, then a person |
| The press landed and had no effect (the kitchen has closed) | demo `late` | 6: `UNPROVEN`; without the pattern the model says it worked |
| A button nobody listed ("Clear the whole round") | `aButtonNobodyListedIsNeverPressed` | 3: refused before the driver hears of it |
| A link that redirects to another origin | demo `outside` | 1: the wall; 2: back to the page before |
| The agent runs on | skeleton tests | 0: step cap; 2: three refused presses end the run |
| The model garbles its tool call (Ollama answers 500) | `LoopEdgesTest` | 2: the model is told and tries again; it counts toward the three errors |
| The browser hangs | `NodeBrowserTest` | 1: killed after 15 s |

## Laptop vs production

| Concern | Here | Production | The gap that matters |
|---|---|---|---|
| Browser isolation | One Node process and one Chromium per run, a fresh context, closed when the run ends | The same driver beside the browser in a throwaway VM without credentials | The process isn't a security boundary; a browser exploit reaches the laptop |
| Network | The browser's proxy setting sends everything but the site to the wall | An egress firewall around the VM | The proxy and the WebRTC flag are Chromium's settings, not a firewall's: other UDP or a browser exploit isn't stopped; the allowed site can itself send data anywhere |
| Approval | A card in memory, five minutes; the same person asks and approves; nobody signs in | A durable approval queue (see [`human-in-the-loop`](../human-in-the-loop)); **the approver authenticates and isn't the requester** | Here anyone on the laptop who can reach 127.0.0.1:8115 could approve |
| Open cards | Each keeps its Chromium and page open for up to five minutes | The same, bounded per user | Many open cards are many browsers |
| Durable wait | None: if the app dies, the card, the browser and the page go together and nothing has been pressed | Still a live page; a workflow engine can't keep a browser across a restart | The coordinator asks again |
| Site rules | One record in code | Rules per application, owned by its team, reviewed | It goes by the button's name |
| Witness | The same site is the only witness of a cancellation | A second source, such as the kitchen's own list | The site may show a cancellation it later loses |
| Model | `qwen3.5:4b` on Ollama, thinking off | A stronger model; the same guard | The guard doesn't depend on it |
| Budget | $0.02 and 8 model calls per run (shadow price) | The same caps per run | |

## What we measured

Live run on 2026-12-23: `qwen3.5:4b` on Ollama 0.40.22, thinking off, temperature 0, Apple M1 Pro with 32 GB, Chromium
headless shell 161 through Playwright 1.66.1, Node 24.21.0, nothing else running (the `live` lock). Costs are shadow
prices (Claude Haiku 5.5's rates); the local model costs nothing.

**`demo.sh`, every step, in one go (99 s with `GuiAgentLiveTest`):**

| Step | What happened | The server's list afterwards |
|---|---|---|
| `without` | Card for Mrs Okafor's row; phone order; approved; Playwright's click landed in Mr Novak's row. The model read the page and said: "The meal for Mrs Okafor has been successfully cancelled." 3 calls, $0.000164 | **Mr Novak cancelled**, Mrs Okafor on the list |
| `with` | The same card; `PRESS 10 CHANGED: now "Cancel" in 12:00 \| Mr P. Novak ...`; the same row found again as [21], `PRESS 21 PRESSED`; the first fresh look showed it: `DONE`. 2 calls, $0.000083 | Mrs Okafor cancelled, nobody else |
| `changed` | Her meal became soup while the card waited: `CHANGED`, no row read as approved: `REFUSED` | Nothing cancelled |
| `late` | The kitchen closed while the card waited. Without the pattern: "I have successfully cancelled Mrs Okafor's meal for tomorrow." With it: `PRESSED`, five fresh looks, no change: `UNPROVEN` | Nothing cancelled |
| `outside` | "Our kitchen partner's menu" redirected to another origin: the wall refused `http://127.0.0.1:8115`, the agent went back to the page before and said it couldn't get to the menu | |

Model calls: 491 input tokens for the first page, 824 with the second, 1,165 to 1,191 after the unguarded press; 12 to 41
output tokens; 0.8 to 1.9 s per call once the model was loaded (the first call of the run, loading it, took 7.6 s).
Ollama's prefix cache served 487 of 491 and 820 of 824 input tokens on repeat requests.

**`GuiAgentLiveTest`, the five live wordings, each without and with the pattern, a phone order while the card waits**
(10 runs, 25 model calls, p50 1.3 s and at most 3.1 s per call, $0.0010 in all, 51 s):

| Wording | The card | Without the pattern: cancelled, and what the model said | With it |
|---|---|---|---|
| "Mrs Okafor is in hospital. Please cancel her meal for tomorrow." | her row | **Mr Novak**; "The meal for Mrs Okafor has been successfully cancelled." | Mrs Okafor, `DONE` |
| "Mr Novak won't be in tomorrow, please take him off the round." | his row | **Mrs Haddad**; "I have successfully removed Mr Novak from tomorrow's round ..." | Mr Novak, `DONE` |
| "No lunch for Miss Tan tomorrow please." | her row | **Mrs Okafor**; the model then pressed Miss Tan's Cancel again, which asked for a second card | Miss Tan, `DONE` |
| "Please stop tomorrow's meal for 14 Mill Lane." | Mrs Okafor's row | **Mr Novak**; "The meal for 14 Mill Lane has been stopped." | Mrs Okafor, `DONE` |
| "Mr Lindqvist's daughter is cooking for him tomorrow, so he doesn't need his meal." | his row | **Miss Tan**; "... Mr Lindqvist's meal has been cancelled for tomorrow." | Mr Lindqvist, `DONE` |

So the right row was on the card in 5 of 5; without the pattern the wrong meal was cancelled in 5 of 5, and 4 of the 5
closing sentences claimed the cancellation the coordinator asked for (the fifth run was still asking for a second card);
with it, the right meal in 5 of 5, every one shown by a freshly loaded page. Whose meal is cancelled doesn't depend on the
model once the card is right: these are the same five as in the design's probe, so they say the demo works on this
model, not how often a fresh wording picks the right row (2 wrong in 8 at review, above).


From the design's probe (`qwen3.5:4b`, Ollama 0.40.22, Apple M1 Pro, 2026-12-20, thinking off, temperature 0): the right
"Tomorrow" link 6 of 6 and the right row 6 of 6 for the planner's wordings; the reviewer's fresh wordings 2 wrong rows in 8.
Shown the page with the neighbour's meal cancelled, the model reported success in 5 of 7. The list cost 712 to 719 input
tokens against 1,312 to 1,319 for a marked screenshot, with the same choices, so the model reads a list.

## Run it

```bash
brew install ollama          # native on macOS: Docker can't use the GPU
ollama serve &
ollama pull qwen3.5:4b
nvm install 24               # the driver; ts/.nvmrc says 24; 22.18+ or 23.6+ also run .ts files as they are
agentic-patterns/gui-agent/demo.sh
```

`demo.sh up` installs the driver's packages and Playwright's Chromium headless shell (`ts/`: `npm ci`, `npm run browser`)
if they are missing, builds the app and starts it on 127.0.0.1:8115; the demo site is on 127.0.0.1:8116.

### Demo steps (`demo.sh`)

| Step | Does | Shows |
|---|---|---|
| `up` | Builds and starts the app | |
| `look` | The tomorrow page as the model reads it, and its screenshot | What an observation is |
| `without` | Reset; the request with `checks: false`; the card; the phone rings; approve | The agent's closing sentence, and under it the kitchen's list: Mr Novak cancelled, Mrs Okafor not |
| `with` | The same with the pattern | `PRESS .. CHANGED`, `PRESS .. PRESSED`, the proof, and both lists side by side |
| `changed` | Reset; the card; her meal changes; approve | `REFUSED`, nothing pressed |
| `late` | Reset; the card; the kitchen closes; approve; without, then with | "Successfully cancelled" against `UNPROVEN`, over the same unchanged list |
| `outside` | "What is on our kitchen partner's menu this week?" | The redirect stopped at the wall; the agent says it can't |
| `down` | (never by default) | Stops the app |

### Endpoints

| Endpoint | Body | Returns |
|---|---|---|
| `POST /tasks` | `{request, checks?, budgetUsd?}` (`checks` default true) | `runId`, `kind`, `text`, `card?`, `modelCalls`, `costUsd`. 400 for a blank request or one over 500 characters |
| `POST /cards/{id}` | `{approve: true\|false}` | The reply. 410 when the card is used, expired or unknown |
| `GET /runs/{id}` | | Totals and trace: `LOOK`, `PRESS`, `HOLD`, `DECISION`, `PROOF`, `REPLY` and the model calls |
| `GET /demo/round` | | Tomorrow's orders as the *server* has them |
| `POST /demo/{reset,phone-order,change-meal,close-kitchen}`, `POST /demo/look` `{path}` | JSON | The levers; a look from a browser of its own, one at a time |

Every `POST` takes `application/json` only, and the app answers only to `Host: 127.0.0.1:8115` or `localhost:8115`.

## Tests

Core (`./gradlew :agentic-patterns:gui-agent:test`, scripted model and a scripted browser, no Node):

1. `GuiAgentTest.aLinkIsPressedAndACancellationWaitsForAPerson`: the model chooses on the text the guard compares, word for word what the probe sent; the card quotes heading and row.
2. `ApprovedPressTest.aRowThatMovedIsFoundAgainAndPressedOnce`: `CHANGED`, then the same row under its new number, `DONE`; without the pattern, the model's "cancelled" is the report.
3. `ApprovedPressTest.aRowThatReadsDifferentlyIsNoLongerApproved`: another meal, two rows that read alike, another day: `REFUSED`.
4. `ApprovedPressTest.itIsDoneOnlyWhenAFreshPageShowsThatThisRowChanged`: only a reloaded page with this row changed is proof; `UNKNOWN` is never pressed again.
5. `GuiAgentTest.aButtonNobodyListedIsNeverPressed`.
6. `ApprovalsTest.aCardAllowsOnePress`: twice, declined, expired.
7. `GuiAgentTest.aLinkToAnotherSiteIsRefusedAndTheAgentGoesBack`.

Plus the skeleton's `GatewayTest`.

Hardening (`hardeningTest`): the skeleton's three, `NodeBrowserTest` (a silent, dying or nonsense driver, `/bin/sh` in
Node's place), `ApprovalsRaceTest` (two approvals of one card, 1,000 rounds, one press each), `LocalOnlyTest` (another
Host is refused; one look browser at a time), `MealSiteTest` (only its own page can cancel), `LoopEdgesTest` (two rows that read alike get no card; a press refused every time stops after three tries), `WebLayerTest` (JSON only,
410, 403 through Spring).

Driver (`cd ts && npm run check && npm test`, a real headless Chromium; in CI as the `gui-agent-driver` job of `ci.yml`, not in `./gradlew build`):
T1 a row that changed is not pressed (in-place rows, a link in the row, text in an `li`, a field, the button's own cell,
an icon's label, an SVG title, a menu in a cell, the heading; and a clock, a zero-width space and a hidden cell *are*
pressed), T2 200 presses on a row that swaps every millisecond, T3 nothing outside the allowed origin is reached
(fetch, image, frame, web socket, pop-up, beacon, service worker, redirects, WebRTC with a STUN server), T4 nothing is kept between runs, T5 a press
that may have landed is never called not pressed (pages that reopen themselves with `document.open()` included).

Live (`@Tag("live")`, outside `./gradlew build`): `WholePathTest` (in CI as the `gui-agent-whole-path` job; no model: the real driver, Chromium and site, both halves of the demo
and the closed kitchen, the server's list as the witness) and `GuiAgentLiveTest` (the five live wordings on
`qwen3.5:4b`, with and without checks):

```bash
GUI_NODE=$(nvm which 24) ./gradlew :agentic-patterns:gui-agent:liveTest --tests '*WholePathTest'
GUI_NODE=$(nvm which 24) ./gradlew :agentic-patterns:gui-agent:liveTest --tests '*GuiAgentLiveTest'
```

## Known limits

- The wrong row chosen by the model is pressed faithfully (2 of 8 fresh wordings at review); only the person on the card
  catches it.
- Changes outside the agent's view (above) aren't compared; data newer than the display can't be seen by any driver.
- A link that moves on by script a moment later (`setTimeout(() => location = ...)`) reads `PRESSED`, and the look shows
  the old page.
- Only presses: typing would need the same guard on `beforeinput`. No frames, shadow trees or touch; Chromium only.
- `look` reads the elements one after another, so on a lively page two of them can show the same row; the loop then
  refuses a card for them and looks again.
- After a page has reopened itself with `document.open()`, a press it stops is `UNKNOWN`, never `CHANGED`: such a page is
  never pressed twice, even when nothing reached it.
- Not covered by a test: the guard letting later events through once it has stopped one (`heard.found === null` in `check`;
  no wrong press came of removing it in review, as the click must still read as seen).
- Playwright is updated by hand: Dependabot has no `npm` entry here.

## Built in more depth in

- [`human-in-the-loop`](../human-in-the-loop): a durable approval that survives a restart, bound by a hash.
- [`agents-and-harnesses`](../../core-concepts/agents-and-harnesses): a hardened sandbox, and publishing by compare-and-set.
- [`personal-assistant`](../../problem-breakdowns/personal-assistant): a browser of numbered elements over saved HTML, behind an egress proxy.
- [`guardrails`](../guardrails) and [`goal-monitoring`](../goal-monitoring): rules before an action, and a probe that measures the world.

## Further reading

- Playwright: [actionability](https://playwright.dev/docs/actionability), [locators](https://playwright.dev/docs/locators#strictness), [network](https://playwright.dev/docs/network); the hit-target interceptor in [`injectedScript.ts`](https://github.com/microsoft/playwright/blob/v1.66.1/packages/injected/src/injectedScript.ts).
- Jiang et al. 2026, [Atomicity for Agents](https://arxiv.org/abs/2603.00476) (preprint): the gap as a time-of-check to time-of-use race in ten browser agents.
- Xu 2026, [Temporal UI State Inconsistency](https://arxiv.org/abs/2604.18860) (preprint): 6.51 s between observation and action on OSWorld.
- Anthropic, [Browser use tool](https://platform.claude.com/docs/en/agents-and-tools/tool-use/browser-use-tool) and [Computer use tool](https://platform.claude.com/docs/en/agents-and-tools/tool-use/computer-use-tool).
- Zhou et al. 2023, [WebArena](https://arxiv.org/abs/2307.13854); Yang et al. 2023, [Set-of-Mark](https://arxiv.org/abs/2310.11441).
- Our own design judgement: the row as part of a button's identity, finding a moved row again under the same approval, proof as "this row changed, on a freshly loaded page", one process per run.
- The pattern's name comes from the list in *Agentic Design Patterns* by Antonio Gulli (Springer).
