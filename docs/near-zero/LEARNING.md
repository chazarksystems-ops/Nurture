# Round 2: kinds of things, surprise, readiness, stirring, cues, pacing log

Learner zero-0.5. What changed, and how it was checked. Every number is a starting guess (`Params` in the learner, `Settings` in the app).

## Learning

| Change | Rule | Where |
|---|---|---|
| Words for kinds of things | A word said about a thing it is looking at also binds to that thing's features (rate `featureRate` 0.7 of the word rate), and away from the features of the other things present. Once a word was said about `kindExamples` (2) different things, the features linked at `kindCoreAt` (0.7) or more are its kind. If the things that share that kind account for `understoodShare` (60%) of its hearings, the word is understood as the kind: it turns to any thing that has all of those features, including ones it never heard called that. A word that meant one thing and is then said about a second similar thing moves to the kind instead of being lost. | `Mind.onLabel`, `judge`, `kindOf`, `lookFor`, `nameFor` |
| Surprise | Every feeling about a thing is compared with what it expected of the thing's features. The size of the miss is that thing's surprise. Features that surprised it lately are learned about faster (Pearce-Hall associability, starts at x1, keeps `assocKeep` 0.7 of its last value). A miss of `surpriseAt` (0.6) or more makes the thing interesting again. In the app a big miss shows as a double take. | `Mind.onFeel`, `Learner.surprise` |
| Readiness | Each word lesson carries a learning gain from the drives, logged with the event: (0.4 + 0.6 energy) x (0.5 + 0.5 curiosity) x (1 - 0.7 stress), never below 0.25 (research note 04). A rested, curious creature learns a word in about 5 namings; a tired, tense one needs more. Old events have no gain and replay at 1. | `Mind.onLabel`, `Creature.learningGain` |
| Pacing log | Worked out from the event log only: time from first play to the first reward, first understood word, first word for a kind, first word said, first like, fear and surprise; sessions per day; signs shown, rewarded, discouraged, let pass. Shown in the Kit. | `Pacing.kt`, `Learner.pacing` |

## New ways to interact

| Interaction | What the user does | What it learns | Where |
|---|---|---|---|
| Stir the water | Drag a finger through the water. A slow swirl is innately pleasant (play); a hard flick (faster than `STIR_FLICK_SPEED`) startles. | Both are touches with habituation and a learned feeling. Once swirls feel good (above 0.3) it drifts toward the finger that makes them. | `TerrariumView.stir`, `Creature.stirred` |
| It looks to you about something new | Make a new thing. After a moment it looks at you, then at the thing. For `REFERENCE_SECONDS` (6) a hold on it reassures and two quick taps warn. | The thing's feeling is set by the cue (social referencing, Sorce et al. 1985), and carries over to things that share its features. | `Creature.feed`, `takeCue` |

New first-time cards: first word for a kind of thing, first surprise, first cue taken.

## Checks

- 38 learner tests pass, including `KindsTest`: two balls make "ball" mean round things and it turns to a green ball it never heard named (not to a red cube); one thing alone is not a kind; a colour word follows colour across shapes; a low gain slows learning and replays exactly; a feeling against expectation is a surprise; the pacing log finds the firsts.
- The app's Kotlin type-checks against the Android API; the phone build is next.
- Pilot (200 agents per condition), new section:

### 4. Words for kinds (share of right turns to a never-seen colour, chance 0.50)

18 namings of things in 3 shapes and 4 colours, then tests on a fifth colour.

| Condition | What happens | Mean | SD | Min | Max |
|---|---|---|---|---|---|
| paired | each word is said about things of one shape, in any colour | 0.79 | 0.08 | 0.67 | 1.00 |
| shuffled | control: each naming uses a word picked at random | 0.50 | 0.01 | 0.42 | 0.50 |
| frozen | control: learning switched off | 0.50 | 0.00 | 0.50 | 0.50 |

Likes and fears with surprise-driven learning rates: 0.99 for paired features (0.96 before), controls at chance.
