# Pacing the first minutes, day and week

What changed in the near-zero app so that a new creature has something to see and do from the first touch through its first week. Every number is a starting guess in `Settings` (app) or `Params` (learner), to tune from logged play. The design rules still hold: no streaks, no guilt, nothing scripted, growth by nights slept never counted as learning.

## What the user sees

| When | Moment | Where in the code |
|---|---|---|
| Minute 0 | A new creature is a faint cloud of ink. No lines rise yet. Hint: "Touch the glass." | `Creature.met`, `TerrariumView.formed`, `InkInput.Body.formed` |
| First touch | It gathers itself into its body over `ARRIVAL_SECONDS` (25 s), then looks at you. That look is a sign you can reward. | `Creature.meet()` |
| Minutes 1 to 3 | After it looks at you, words said within `FACING_YOU_SECONDS` (8 s) are about **you**. "hello" (or its name) can be understood in the first session; once understood it turns to face you when it hears it. | `Creature.YOU`, `present()`, `attendedRef()` |
| Every naming | From about the 2nd naming (strength `Params.glanceAt` 0.5) it glances at the thing without turning. At 0.8 it turns as before. If it loses a word it looks from thing to thing. | `Mind.glanceFor`, `HeardResult.glance` |
| While you are there | Idle sign lines come when you have touched, talked or made a thing in the last `ACTIVE_SECONDS` (30 s). While you are away, about one a minute. | `Creature.idleMoment` |
| Rewarding a sign | The reward goes to the word's own situation ("heard:hello") in full and to the general one ("heard") at half. Until a word has `Params.ownContextAfter` (3) rewards of its own, the general one decides. | `Mind.pickActionIn`, `Learner.signIn` |
| Same day | A daytime tuck-in of `NAP_MINUTES` (30) or more is a nap: up to `Params.napPromotions` (2) understood words settle, once a day. No age is added. Waking from a nap carries no stress. | `Learner.nap`, `Creature.wake` |
| Each morning of week 1 | A small change grows overnight and a card says what: tail (night 1), a tint of the colour it likes best (2), finer ink (3), more signs to choose from (4), a little bigger (5), more wisps (6), finer ink (7). It wakes facing you and may greet you with a word it has for you. | `Creature.BODY_STEPS`, `SIGNS_LATER`, `TerrariumView` |
| Firsts | A card, shown once and kept in the transcript as a milestone note: first reward, first word understood, first word said, first like, first fear, first nap word. Each states the evidence (for example how many times it heard the word). | `Creature.firstTime` |
| Hints | One at a time, each gone for good once done: touch the glass, tap a line to reward it, say hello while it looks at you, tap a thing and give it a word. | `Creature.hint` |
| Things | Things stay until the user takes them out (the 40-look removal is gone). The first `EARLY_THINGS` (5) ever are extra interesting. | `Creature.pickNotice`, `feed` |

Young creatures start with three signs per situation instead of four or five; the rest join from night `SIGNS_WIDEN_AT_NIGHT` (4). `SOCIAL_START` went from 20 to 35 so touches feel welcome from the start.

A creature raised before this change keeps its history: on first open it is marked as met, and firsts it has already passed are not shown again.

## Learner changes (zero-0.4)

- New event `nap` with the words it settles (applies like `night` but adds no night). Older logs replay unchanged.
- `sign` events may carry `base` (the general situation). Replay ignores it.
- Queries only, no change to replay: `glanceFor`, `pickActionIn`, `rewardsIn`, `favourite`, `wordInfo`.
- Tests: `PacingTest` (you as a referent, glance threshold, nap limits and replay, per-word situations).

## Pacing study

`cd zero && ../gradlew pace` simulates a user on a fresh creature saying "hello" every 15 s (or 3 s after a look, 60% of the time) and rewarding looks 80% of the time. Exploratory, for tuning; not an experiment-register entry. Result at the time of this change:

Learner zero-0.4. 200 simulated users per row; "hello" every 15 s, or 3 s after a look-you 60% of the time; look-you rewarded 80% of the time; facing lasts 8 s.

| Signs on hearing | Reward situation | Temperature | First reward (median m:s) | "hello" understood (median m:s) | Hearings needed (median) | Looks at you on "hello" after 15 min | Looks at you on a new word |
|---|---|---|---|---|---|---|---|
| 4 (today) | general only | 0.30 | 0:33 | 1:21 | 8 | 0.90 | 0.90 |
| 4 (today) | general only | 0.25 | 0:33 | 1:21 | 8 | 0.95 | 0.95 |
| 4 (today) | per word, half to general | 0.30 | 0:33 | 1:33 | 8 | 0.90 | 0.64 |
| 4 (today) | per word, half to general | 0.25 | 0:33 | 1:21 | 8 | 0.95 | 0.71 |
| 3 (early repertoire) | general only | 0.30 | 0:30 | 1:06 | 7 | 0.93 | 0.93 |
| 3 (early repertoire) | general only | 0.25 | 0:30 | 1:06 | 7 | 0.96 | 0.96 |
| 3 (early repertoire) | per word, half to general | 0.30 | 0:30 | 1:06 | 7 | 0.93 | 0.72 |
| 3 (early repertoire) | per word, half to general | 0.25 | 0:30 | 1:06 | 7 | 0.96 | 0.78 |

With one thing in the tank as well (so unattended words spread over it too) the numbers came out the same: the hearings that count are the ones while it faces you.

Reading: three starting signs bring the first reward and "hello" understood sooner (median about 1 minute). Per-word situations keep the same speed while cutting how often a reward on "hello" spills over to a new word (0.93 to 0.72 at temperature 0.3). Temperature stays at 0.3: 0.25 is slightly faster but spills over more.
