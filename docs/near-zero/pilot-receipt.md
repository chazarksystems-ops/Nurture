# Near-zero pilot receipt

Learner zero-0.2, Params(alpha=0.3, unattendedFactor=0.6, understoodAt=0.8, understoodMargin=0.2, understoodShare=0.6, loseAt=0.5, loseShare=0.4, correctRate=0.5, habDecay=0.7, habRecoverPerMin=0.05, dishabituateTo=0.6, temperature=0.3, maxPromotions=8, plastic=true)
30 independent agents per condition (seeds 1000..1029), 4 objects, two on show at a time.
Exploratory smoke run: no thresholds were frozen beforehand.

## 1. Symbol grounding (share of correct picks, chance 0.50)

60 naming episodes, then one night, then 200 test trials per agent.

| Condition | What happens | Mean after | SD | Min | Max | Mean before | Understood at the end | Said after night |
|---|---|---|---|---|---|---|---|---|
| attended | caregiver names what it is looking at | 1.00 | 0.00 | 1.00 | 1.00 | 0.50 | 4.0 | 4.0 |
| cross_situational | names one of two things, no attention cue | 1.00 | 0.00 | 1.00 | 1.00 | 0.50 | 3.9 | 3.9 |
| shuffled | control: symbols unrelated to what is present | 0.45 | 0.15 | 0.23 | 0.75 | 0.50 | 0.1 | 0.1 |
| frozen | control: learning switched off | 0.50 | 0.03 | 0.43 | 0.57 | 0.50 | 0.0 | 0.0 |
| lesioned | control: trained, then word table wiped | 0.50 | 0.03 | 0.43 | 0.57 | 0.50 | 0.0 | 0.0 |

## 2. Contingency (share of the last 20 of 80 choices that were the paying action, chance 0.25)

| Condition | What happens | Mean | SD | Min | Max |
|---|---|---|---|---|---|
| contingent | one action pays off | 0.92 | 0.06 | 0.80 | 1.00 |
| yoked | control: same rewards, unrelated to its actions | 0.27 | 0.21 | 0.00 | 0.75 |
| frozen | control: learning switched off | 0.27 | 0.08 | 0.15 | 0.45 |

## 3. Likes and fears (share of never-seen things whose feeling it expects correctly, chance 0.50)

12 things, 40 visits, then 40 brand-new things per agent.

| Condition | What happens | Mean | SD | Min | Max |
|---|---|---|---|---|---|
| paired | one feature goes with good feelings, another with bad | 0.96 | 0.04 | 0.88 | 1.00 |
| shuffled | control: same feelings, handed out at random | 0.47 | 0.18 | 0.08 | 0.88 |
| frozen | control: learning switched off | 0.51 | 0.06 | 0.38 | 0.68 |
| lesioned | control: trained, then likes and fears wiped | 0.51 | 0.06 | 0.38 | 0.68 |

## How to read this

- Reproduce with `cd zero && ../gradlew pilot` (add `-Pagents=2000` for more agents). Same seeds give the same numbers.
- Status: executed in a cloud container, not independently reproduced, no thresholds frozen beforehand. It shows the learning rules do what they were written to do in a toy world. It is not evidence about the phone app or about play with a person.
- The shuffled controls have a wide spread per agent because a handful of symbols or features makes a coarse score. Over 2000 agents their means are 0.50.
- Falsely understood words. In learner 0.1 a word stayed "understood" for good once it passed its threshold, and on random labels about 0.4 words per agent ended up marked understood (0.3 over 2000 agents). In 0.2 a word must also have been heard with its referent most of the time, and it loses "understood" when the evidence turns against it. On the same random labels this run shows 0.1 per agent with 30 agents, and it rounds to 0.0 over 2000 agents. Real learning is unchanged (4.0 and 3.9 of 4 words).
- "Said after night" is zero before the night by construction, so it checks the sleep gate works, not that speaking was learned.
- Likes and fears are tested on things it has never met, with new ids, so it cannot score by remembering individual things.
