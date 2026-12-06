# Near-zero pilot receipt

Learner zero-0.1, Params(alpha=0.3, unattendedFactor=0.6, understoodAt=0.8, understoodMargin=0.2, habDecay=0.7, habRecoverPerMin=0.05, dishabituateTo=0.6, temperature=0.3, maxPromotions=8, plastic=true)
30 independent agents per condition (seeds 1000..1029), 4 objects, two on show at a time.
Exploratory smoke run: no thresholds were frozen beforehand.

## 1. Symbol grounding (share of correct picks, chance 0.50)

60 naming episodes, then one night, then 200 test trials per agent.

| Condition | What happens | Mean after | SD | Min | Max | Mean before | Understood | Said after night |
|---|---|---|---|---|---|---|---|---|
| attended | caregiver names what it is looking at | 1.00 | 0.00 | 1.00 | 1.00 | 0.50 | 4.0 | 4.0 |
| cross_situational | names one of two things, no attention cue | 1.00 | 0.00 | 1.00 | 1.00 | 0.50 | 3.9 | 3.9 |
| shuffled | control: symbols unrelated to what is present | 0.45 | 0.15 | 0.23 | 0.75 | 0.50 | 0.4 | 0.4 |
| frozen | control: learning switched off | 0.50 | 0.03 | 0.43 | 0.57 | 0.50 | 0.0 | 0.0 |
| lesioned | control: trained, then word table wiped | 0.50 | 0.03 | 0.43 | 0.57 | 0.50 | 0.0 | 0.0 |

## 2. Contingency (share of the last 20 of 80 choices that were the paying action, chance 0.25)

| Condition | What happens | Mean | SD | Min | Max |
|---|---|---|---|---|---|
| contingent | one action pays off | 0.92 | 0.06 | 0.80 | 1.00 |
| yoked | control: same rewards, unrelated to its actions | 0.27 | 0.21 | 0.00 | 0.75 |
| frozen | control: learning switched off | 0.27 | 0.08 | 0.15 | 0.45 |

## How to read this

- Reproduce with `cd zero && ../gradlew pilot` (add `-Pagents=2000` for more agents). Same seeds give the same numbers.
- Status: executed once in a cloud container, not independently reproduced, no thresholds frozen beforehand. It shows the learning rules do what they were written to do in a toy world. It is not evidence about the phone app or about play with a person.
- The shuffled control has a wide spread per agent because four symbols make a coarse score. Over 2000 agents its mean is 0.50.
- A real weakness the control exposes: on random labels about 0.4 words per agent still get marked "understood". "Understood" latches once a word passes its threshold, and a short lucky streak can pass it. A demotion rule or a stricter threshold would fix that; neither is built.
- "Said after night" is zero before the night by construction, so it checks the sleep gate works, not that speaking was learned.
