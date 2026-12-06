# The event log: integrity, identity and undo

The event log is the creature. This note says what the log guarantees, what it
does not, and how the app behaves when something is wrong with it. The ideas
were carried over from an earlier project's memory store and rewritten for
this one; no code or data was shared.

## Format numbers

Every line carries a format number `v`. It fixes how the line is encoded and
hashed.

| `v` | Line | Hash |
|---|---|---|
| 0 | no `v` field (the first logs) | SHA-256 of the canonical JSON of `{seq, t, type, data, prev}` |
| 1 | `"v":1` | SHA-256 of `nurture.zero.event.v1`, a newline, then the canonical JSON of `{v, seq, t, type, data, prev}` |

- Old logs still open. New events are written as format 1 after them, in the
  same chain.
- The label in front of format 1 keeps an event's hash from ever matching the
  hash of another kind of record (the anchor uses its own label).
- A line with a format number this code does not know is refused, not guessed at.
- Changing the hash or the encoding later means adding format 2. Old lines are
  never rewritten.
- The birth event also records the hash and encoding names and the learner
  version.

`zero/src/test/resources/golden-events.json` holds published vectors for both
formats (text outside ASCII, an emoji, control characters, nulls, empty lists,
nested maps, large numbers). Their hashes were computed outside the Kotlin
code. If one ever fails, the format changed: add a format and new vectors.
**Never edit a published vector.**

## Identity: an existing creature must never look like a new one

At birth a creature gets a random id, written in its first event. Beside the
log sits a small anchor file (`zero-events.jsonl.anchor`) holding the id, the
number of events and the last hash. It is rewritten, whole or not at all,
after every saved event.

| Log | Anchor | At start |
|---|---|---|
| present, valid | matches | opened |
| present, valid | absent (a log from before anchors) | adopted: an anchor is written and the kit says so |
| one or more events ahead of the anchor | present | opened, anchor caught up (a crash between the two writes) |
| absent | present | **refused**: the log is missing |
| shorter than the anchor says | present | **refused**: part of its life is missing |
| valid but another creature's, or a different history | present | **refused** |
| any | unreadable | **refused** |
| absent | absent | first run: a new creature is born |

When the log is refused or fails its hash check, the app holds the creature
still: it does nothing and learns nothing. A dialog explains and offers
*Try again*, *Leave it*, or *Start a new creature*. Starting a new one is
always the user's own choice; the old log and anchor are renamed
(`zero-events.set-aside-<time>.jsonl`), never deleted.

What this does not do: it catches accidents (a file deleted, truncated,
restored from an old copy, or swapped). It is no defence against someone who
replaces the log and the anchor together, and a hash chain never shows that
what was written is true.

## Taking something back

Nothing in the log is ever edited or removed. To undo a lesson, a `retract`
event is appended that names the old event by its number. The mind is then
rebuilt by replaying the log and passing over what was taken back, so the
result is exactly the mind it would have had if the lesson had never happened
(a test checks this bit for bit).

- Can be taken back: a heard word (`label`), a pat or poke (`marker`), a
  `touch`, a `feel`. Not its birth, its nights, or its own sounds.
- In the app: the science kit shows *Take back "word"* for the last word
  lesson of the session.
- The count of taken-back events shows in the kit's report.

## When an event cannot be saved

An event is on disk before the mind may change. If a write fails (storage
full, a failing disk), the learner enters a fault state:

- the event is not applied, and no later event is written or applied;
- the app holds the creature still and says "cannot save: not learning";
- *Try again* opens the log afresh, which cuts off any half-written line and
  brings back everything that was saved.

It never switches quietly to "carry on without saving".

## Layered expressions

`body/ExpressionLayers.kt` is the one door to the body. It does not change how
an expression looks; it decides which one is shown when several arrive close
together.

| Layer | Expressions | Rule |
|---|---|---|
| Reflex | perk, startle, squish, flinch | shown at once; newest wins |
| Reaction | curious, excited, droop, happy, yawn, and any sound it makes | waits until the body is free; one is kept, the newest |
| Idle | blip, look | dropped if the body is busy |

Hold times (450 ms reflex, 1100 ms reaction, 500 ms idle) are first guesses to
tune on a phone.

## Not checked yet

- None of the app side has been built with the Android SDK or run on a phone.
  It type-checks against the Android API.
- The anchor adds a second small synced write per event. Its cost on a phone
  is unmeasured.
