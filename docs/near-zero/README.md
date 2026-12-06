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
| Drop a thing in | Nothing yet. The thing reaches it as an opaque id; it cannot read it | It looks at new things first and loses interest as they become familiar |
| Tap a thing and give one word | The word binds to that thing. About five times and it understands the word | It perks up, then hops when the word clicks. Status line: "understands N" |
| Talk while it is looking at a thing | The words bind to what it is looking at | Say a word it understands and it turns to that thing |
| Talk while it is looking at nothing | The words spread thinly over everything on the floor, and sort themselves out across different scenes | Slower learning |
| Tap or hold the creature | How each kind of touch usually feels | The same touch over and over fades until it yawns. Rest or the other touch brings it back |
| Pat or poke a sound it made | Patted babble sounds come back more often, poked ones less | Its babble drifts toward what you pat |
| Tuck in for a full night | Understood words settle | Next morning it can say them when it looks at the thing. Status line: "says M" |

Until its first night it only babbles (`ba`, `du`, `mi`...). **Kit** shows
every word with its strength and what it points at, the touch profile, and
the event log's state.

## How it works

`zero/` is a plain Kotlin module with no Android in it.

- **Event log** (`EventLog.kt`): every interaction is appended to a
  hash-chained file before the mind is allowed to change. The whole chain is
  checked each time the app starts. A log that fails the check is set aside
  and reported, never silently used or deleted.
- **Mind** (`Mind.kt`): a few small tables (word to thing strengths, touch
  profile, habituation, action values). It changes only by applying events, so
  replaying the log rebuilds exactly the same mind.
- **Rules**: the delta rule `V <- V + 0.3 * (outcome - V)`, habituation
  (response x 0.7 per repeat, recovering 5% of the gap per minute), softmax
  choice. Starting numbers are from research note 04.

## What it is given rather than learns

A literal blank slate is impossible, so the priors are written down (and
recorded in the log's first event):

- Things arrive already separated, as opaque ids. The same text dropped in
  twice is the same thing.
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

## Run it without a phone

```
cd zero
../gradlew test     # 13 tests: log integrity, replay, learning rules, controls
../gradlew pilot    # headless pilot, prints the receipt
```

See [pilot-receipt.md](pilot-receipt.md) for the first run.

## Not built or not checked yet

- The Android side of this branch has not been compiled or run on a phone.
  The `zero/` module is compiled and tested.
- No forgetting, no word families, no demotion of a wrongly "understood" word.
- Only two touch gestures. No tricks, no sound or rhythm, no item properties.
- The old transcript file still runs beside the new event log.
- The LLM code is still in the tree, unused; the native build is switched off
  in `gradle.properties`.
