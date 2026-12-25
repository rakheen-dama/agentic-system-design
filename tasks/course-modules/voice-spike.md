# Voice spike: can a booking call on this Mac feel like a conversation?

**No, not with this setup:** the caller waits 1.7 s (Claude Haiku 5.5) or 2.4 s (`qwen3.5:4b`) at the median and about 5 s at p95, where people
leave [about 0.2 s](https://pmc.ncbi.nlm.nih.gov/articles/PMC2705608). Interrupting does work, and the record can hold what the caller heard to
within about a word.

2026-12-25, M1 Pro, 32 GB, other apps open (load average 12 to 44). Throwaway Python calling Ollama and Claude directly; speech on the CPU
(Silero VAD 6.3, Smart Turn v3.2, Nemotron streaming 0.6B, Pocket TTS 4.0.1). Prompt of about 250 tokens, thinking off, no tools. Claude
cost: at most $0.0164.

## From the caller's last word to the first sound

Milliseconds, p50 / p95, warm; the parts' medians don't add up to the total. The fastest of 240 turns took 1.2 s.

| Part | 4B, first (n=72) | 4B, changed (n=48) | Haiku, first (n=72) | Haiku, changed (n=48) |
|---|---|---|---|---|
| Turn is over (with 200 ms of silence) | 294 / 3042 | 286 / 3043 | 285 / 3042 | 285 / 3044 |
| Transcript finished | 407 / 916 | 404 / 688 | 411 / 746 | 370 / 460 |
| Model's first token | 986 / 1272 | 770 / 1294 | 624 / 863 | 657 / 848 |
| First speakable chunk | 331 / 687 | 350 / 706 | 94 / 229 | 91 / 231 |
| First audio | 240 / 727 | 313 / 549 | 205 / 537 | 270 / 523 |
| Silence at the start of that audio | 410 / 563 | 20 / 20 | 411 / 584 | 20 / 20 |
| **Total** | **2829 / 5701** | **2396 / 5439** | **2151 / 5144** | **1747 / 4523** |

- **Changed after the first numbers:** the leading silence is cut, and a one-token call every 1.5 s keeps the 4B's prompt cache alive (reused
  in 1 of 72 turns before, 13 of 48 after). The first version also met a busier machine: with the same voice and similar load the gain was
  2.55 to 2.14 s (4B) and 1.98 to 1.66 s (Haiku).
- **The p95 is the turn detector:** in 46 of 240 turns it said "not finished", and its default is then to wait for 3 s of silence.
- **Cold:** the 4B's first token took 2.7, 5.0 and 6.9 s with loading; the speech models load in 8 to 15 s.

## Hearing the caller (216 recordings, 9 synthetic voices, untimed)

- A pause of 0.5 to 1.5 s in mid-sentence was taken for the end in 33 of 54 recordings; so was a comma or full stop inside the turn in 60 of the
  other 162. (The timed runs ignored such cuts and listened on.) Waiting for 1 s of silence instead: 25 and 1, with every reply 0.8 s later.
- 44 of 333 booking details were wrong: 26 of 45 names and 18 of 288 others; "No." was lost 9 times out of 9. Parakeet 0.6B v2, run over the
  finished turn, got 29 wrong in about the same time at the median.

## Interruption (32 trials, 0.2 to 9 s into the answer)

The sound stopped every time, 0.22 s after the caller began (worst 0.35 s); so it did for "mm-hm" and "okay" (8 of 8). The 4B was still
generating in 9 of 16 trials and was cancelled. In a separate test, the next request then got a token in 0.12 s, against 15.6 s if the old call ran on (n=5 each).
Haiku had always finished before the interruption; cut on purpose, its stream closed within 20 ms (8 of 8) from the reading thread, but
closing it from another thread hung for 30 s in 3 of 5.

## The record

Callers had heard 2 to 26 words of answers 45 to 150 words long. Taking the played share of the cut sentence's letters found the right last
word in 19 of 32 trials and was never more than one word off; at 87 random cuts, 47 exact, 81 within one, worst 3. (Yardstick: a second
recogniser's word times, p95 error 0.2 s on 84 words with known positions.)

It matters: in one written example the caller heard only the first of three slots, Thursday, and said "that one". With the generated text as
history Haiku took Thursday in 3 of 10 runs and mostly offered a Monday nobody had heard; with the heard text, 10 of 10. The 4B did badly
either way (7 and 2 of 10).

## What the laptop leaves out

Microphone, room, phone line, real accents, and a sound card's delay: the speaker was a clock. Without echo cancelling, the assistant's own
voice at -40 dB set off the detector in 43 of 43 sentences. There was no booking tool, and each tool call adds a model round.

## Recommendation: build it, with a different promise

Teach **"the record says what the caller heard"**, not "it feels like a person": the failure shows on screen and code can own the guarantee.
The module would need Haiku for the spoken demo (4B as the comparison, the wait shown as it is); Python for speech and Java for turns, cancelling, record
and booking; every detail read back, names spelled or matched to a customer list; the browser's echo cancelling or headphones; and a licence
check (Nemotron has NVIDIA's own licence, each Pocket TTS voice has its own). First try ten recordings of real people: the turn detector and the names
are the weakest parts, and synthetic voices can't settle either.
