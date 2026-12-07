# Near-zero branch

An experimental arm of Nurture. On this branch the creature has **no language
model**. It is born knowing no words and nothing about its world, and
everything it comes to know it gets from play. The LLM app on `main` is kept
as the comparison arm.

This branch installs as a separate app, **Nurture zero**
(`dev.nurture.pt1.zero`), so both arms can sit on the same phone.

## What it can do so far (first pilot)

| You do | It learns | You see |
|---|---|---|
| Drop a thing in, with a colour, size, shape, glow or softness | Nothing yet. The thing reaches it as an opaque id with opaque features; it cannot read the name | It looks at new things first and loses interest as they become familiar |
| Pet it while it looks at a thing | It comes to like that thing, and new things that share its features | It wiggles when it looks at liked things and looks at them more |
| Shake the phone while it looks at a thing | It comes to fear that thing, and new things that share its features | It flinches at feared things and looks at them less |
| Tap a thing and give one word | The word binds to that thing. About five times and it understands the word | It perks up, then hops when the word clicks. Status line: "understands N" |
| Talk while it is looking at a thing | The words bind to what it is looking at | Say a word it understands and it turns to that thing |
| Talk while it is looking at nothing | The words spread thinly over everything on the floor, and sort themselves out across different scenes | Slower learning |
| Tap or hold the creature | How each kind of touch usually feels | The same touch over and over fades until it yawns. Rest or the other touch brings it back |
| Pat or poke a sound it made | Patted babble sounds come back more often, poked ones less | Its babble drifts toward what you pat |
| Poke a word it said about a thing | A correction: the word pulls away from that thing | Poke it twice and it stops using the word for that thing |
| Use a known word for something else | The old meaning is lost and has to be re-learned | "understands N" goes down; Kit shows "lost 1x" |
| Tuck in for a full night | Understood words settle | Next morning it can say them when it looks at the thing. Status line: "says M" |

Until its first night it only babbles (`ba`, `du`, `mi`...). **Kit** shows
every word with its strength and what it points at, the touch profile, and
the event log's state.

## How it works

`zero/` is a plain Kotlin module with no Android in it.

- **Event log** (`EventLog.kt`): every interaction is appended to a
  hash-chained file before the mind is allowed to change. The whole chain is
  checked each time the app starts. A log that fails the check, has gone
  missing, has lost its end, or belongs to another creature is never used,
  never deleted, and never replaced by a new creature on its own: the creature
  is held still and the user chooses. See [LOG_INTEGRITY.md](LOG_INTEGRITY.md).
- **Mind** (`Mind.kt`): a few small tables (word to thing strengths, touch
  profile, habituation, action values, likes and fears per feature). It changes only by applying events, so
  replaying the log rebuilds exactly the same mind.
- **Rules**: the delta rule `V <- V + 0.3 * (outcome - V)`, habituation
  (response x 0.7 per repeat, recovering 5% of the gap per minute), softmax
  choice. Starting numbers are from research note 04.

## What it is given rather than learns

A literal blank slate is impossible, so the priors are written down (and
recorded in the log's first event):

- Things arrive already separated, as opaque ids. The same label dropped in
  twice is the same thing.
- Things arrive with opaque feature keys (colour, size, shape, glow, soft).
- A feeling it has while with a thing attaches to that thing's features.
- Speech arrives already cut into word forms.
- A fixed pool of twelve babble sounds.
- The learning rules themselves and their rates.
- How a touch feels comes from the drives (welcome when it wants company, too
  much when tense).

## Choices made to get started

Both were open questions. They are easy to change.

- **When learning happens:** both speeds. Understanding changes at once;
  being able to *say* a word waits for a full night.
- **Hashing:** SHA-256 over canonical JSON (sorted keys, whole numbers only).
  Every line carries its format number, so a different hash later is a new
  format beside the old lines, not a rewrite.

## Run it without a phone

```
cd zero
../gradlew test     # 38 tests: log integrity, identity, taking back, save faults, replay, learning rules, controls, pacing, kinds
../gradlew pilot    # headless pilot, prints the receipt
../gradlew pace     # first-session pacing study
```

See [pilot-receipt.md](pilot-receipt.md) for the first run, [PACING.md](PACING.md) for how the first minutes, day and week are paced, and [LEARNING.md](LEARNING.md) for words for kinds of things, surprise, stirring the water and cues.

## Not built or not checked yet

- The Android side of this branch has not been compiled or run on a phone.
  The `zero/` module is compiled and tested.
- No forgetting with time and no word families. A word's history is never
  aged out, so re-teaching a word a new meaning after long use is slow.
- A thing's properties show only as words in its floor label. Nothing is drawn
  in colour or shape yet.
- No way yet to say "not that" when it turns to the wrong thing on hearing a
  word. Correction works only on words it says.
- Only two touch gestures. No tricks, no sound or rhythm.
- The old transcript file still runs beside the new event log.
- The LLM code is still in the tree, unused; the native build is switched off
  in `gradle.properties`.
