# 24 letters to Sedgeholt Mill: a sheet for their author

You write letters from customers, and for each a key that says what a right plan is. You have three files and need no others: this sheet, `world.py` (the same data, and a function that counts every possible plan) and `check_letters.py`. Please look at nothing else
of this project: the letters are worth something only if their author doesn't know how they will be read.

## The business

Sedgeholt Mill (invented) hires out an old mill for parties. Each letter is one customer's, for one evening, with a form beside it: guests, from when until when (full hours), and the budget in pounds. A party can have **music, a supper and games for the children**: at most one entry of each.

**Rules**

- One room holds one thing at a time. Two things may run at the same time in two rooms. To begin when the other ends is fine.
- The budget is for everything together. A supper's price is for each guest.
- Everything starts on the full hour, not before the party begins, and is over when the party ends.
- A party has at least one guest, lasts one to ten hours, and lies between 10:00 and 23:00.

**Rooms**

| Room | Guests | Sockets | Indoors | Without steps | Closes |
|---|---|---|---|---|---|
| `MILL_FLOOR` | 120 | yes | yes | yes | 23:00 |
| `LOFT` | 45 | yes | yes | no | 23:00 |
| `YARD` | 150 | no | no | yes | 21:00 |

**Music** (a price for the evening)

| | Name | Price | Hours | Needs a socket | `style` | `loud` | `dance` |
|---|---|---|---|---|---|---|---|
| M1 | The Tin Larks | £480 | 2 | yes | folk | yes | yes |
| M2 | Dora Finch | £180 | 1 | no | classical | no | no |
| M3 | Blue Kettle Trio | £420 | 2 | yes | jazz | no | no |
| M4 | Night Bus | £650 | 2 | yes | pop | yes | yes |
| M5 | Two Left Boots | £260 | 2 | no | folk | no | yes |
| M6 | DJ Marrow | £300 | 2 | yes | pop | yes | yes |
| M7 | The Quarter Strings | £390 | 1 | no | classical | no | no |
| M8 | Brass Tacks | £520 | 1 | no | jazz | yes | yes |
| M9 | Ivo and Pearl | £220 | 1 | no | folk | no | no |
| M10 | Velvet Hour | £560 | 2 | yes | jazz | no | yes |
| M11 | Kitchen Table Choir | £150 | 1 | no | folk | no | no |
| M12 | Marimba Street | £340 | 2 | no | folk | yes | yes |

**Supper** (a price for each guest)

| | Name | Price a guest | Hours | Where | `vegan` dishes | `nutfree` | `glutenfree` | `hot` | `seated` at tables |
|---|---|---|---|---|---|---|---|---|---|
| S1 | Hob and Ladle | £14 | 2 | any room | yes | yes | no | yes | yes |
| S2 | The Smoke Cart | £11 | 2 | `YARD` only | no | yes | yes | yes | no |
| S3 | Fold and Crumb | £9 | 1 | any room | yes | no | no | no | no |
| S4 | Saffron Lane | £19 | 2 | indoors only | yes | yes | yes | yes | yes |
| S5 | Long Table Suppers | £27 | 2 | indoors only | yes | yes | yes | yes | yes |
| S6 | Pizza from the Van | £10 | 1 | `YARD` only | yes | yes | no | yes | no |
| S7 | Cheese and Quince | £12 | 1 | any room | no | no | yes | no | no |
| S8 | Rice Boat | £13 | 1 | any room | yes | no | yes | yes | no |
| S9 | Garden Gate | £16 | 1 | any room | yes | yes | yes | no | yes |
| S10 | Roast and Co | £22 | 2 | indoors only | no | yes | no | yes | yes |

**Games for the children**

| | Name | Price | Hours | Where | Needs a socket | Ages `lo` to `hi` | `quiet` |
|---|---|---|---|---|---|---|---|
| G1 | Owl and Mouse | £160 | 1 | indoors only | no | 3 to 7 | yes |
| G2 | Lantern Workshop | £210 | 2 | any room | no | 5 to 12 | yes |
| G3 | Bounce Barn | £240 | 2 | indoors only | yes | 4 to 11 | no |
| G4 | Trail of the Miller's Cat | £120 | 1 | `YARD` only | no | 6 to 12 | yes |
| G5 | Circus Hour | £280 | 1 | any room | no | 7 to 15 | no |
| G6 | Mr Pockets | £190 | 1 | any room | no | 4 to 10 | yes |
| G7 | Robot Bench | £330 | 2 | indoors only | yes | 9 to 15 | yes |
| G8 | Giant Games | £90 | 2 | `YARD` only | no | 5 to 15 | no |
| G9 | Story Corner | £80 | 1 | any room | no | 3 to 9 | yes |
| G10 | Shadow Screen | £150 | 1 | indoors only | yes | 6 to 14 | yes |

## What is wanted

24 letters of three kinds:

| `kind` | How many | |
|---|---|---|
| `possible` | 14 | The customer wants all three parts, and there is at least one plan that has everything |
| `impossible` | 5 | There is no plan with everything that is asked for. For different reasons: the money; rooms and hours; no entry has what is asked |
| `fewer` | 5 | The customer wants one or two of the three parts, says so, and there is a plan. "We bring our own music", "no children are coming" |

- **At least 6 of the 24 name an order between two parts** ("the games have to be over before we eat"), in six different wordings, and in both directions. **At least 2 name an hour** ("no music before eight").
- The letters are by different people: short and long, chatty and dry, organised and not. Different occasions, sizes, budgets and times of day. Say what is wanted as people say it, and not in the words of the tables above.
- Mix in things that don't matter: a story, a greeting, a question about parking.
- Don't name an entry or a room by its name. Customers don't know the catalogue.
- The numbers of the form stand in the letter, too, and are the same.
- **A wish that the key can't say isn't written.** If a sentence could be read in two ways, rewrite it until a stranger reads it in one. Whatever the letter asks for stands in the key, and nothing else does: "I'd love a harp" is a wish for `classical`, if anything, so don't write it.
- If children come, their ages are said, and the key has the youngest and the oldest.
- A letter has at most 1,500 characters.

## The file

One JSON list, `exam-letters.json`. Every letter has exactly these seven fields (the example isn't one of the 24):

```json
[
 {"id": "K1", "kind": "possible",
  "request": "Good morning! My brother turns fifty and we'll be 30, from six to eleven in the evening. ...",
  "party": {"guests": 30, "opens": 18, "ends": 23, "budget": 1400},
  "parts": ["music", "supper", "games"],
  "wishes": {"music": [["loud", "==", false]],
             "supper": [["vegan", "==", true], ["start", "<=", 19]],
             "games": [["lo", "<=", 6], ["hi", ">=", 10]]},
  "order": [["games", "supper"]]}
]
```

- `id`: K1 to K24. `parts`: what the customer wants, and no other part.
- `wishes`: for each part a list of `[field, operator, value]`, all of which have to hold. A part without a wish can be left out.
  - music: `style` (`folk`, `classical`, `jazz`, `pop`), `loud`, `dance`. Supper: `vegan` (has vegan dishes), `nutfree`, `glutenfree`, `hot`, `seated`. Games: `lo`, `hi`, `quiet`.
  - every part: `cost` (pounds, for this party), `room`, `indoors`, `stepfree`, `start`, `end` (full hours).
  - operators: `==`, `!=`, `<=`, `>=`, and `in` with a list of values. Yes and no are `true` and `false`.
  - children from 6 to 10: `["lo", "<=", 6], ["hi", ">=", 10]`. Whoever wants games has both, each once, and always with these two operators.
  - somebody who can't climb stairs and should be at everything: `["stepfree", "==", true]` for each part.
- `order`: pairs; the first is over before the second starts. An empty list, if the letter names none.

Before you hand the file in: `python3 check_letters.py exam-letters.json`. It counts the plans of each letter, tells you the right `kind`, and says what is missing. Then read each letter once more beside its key.
