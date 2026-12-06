# Nurture pt1: Interaction and Teaching Spec

Dec 5, 2026 · user

## Where the creature stands

The phone creature can sense, react and speak in fragments, but nothing it experiences changes it yet. This spec proposes new ways to play with it and a way for each of them to teach it something. Everything here is a proposal for the user to pick from.

What version 2 of the phone app already does:

- **Senses:** light, warmth, being shaken, being touched, items on its floor, and the user's words.
- **Speech:** a fragment of at most 4 small words, one more word per full night of sleep, up to 12.
- **Body:** wordless movements and chirps for about half of its idle moments, and a reflex when something happens.
- **Care:** drop in, talk, tuck in and wake, and the four drives.
- **Marks:** tap a thought to pat it, hold to poke it. Both are logged in the transcript and nothing uses them yet.

The design it builds on is the [pt1 design spec](https://claude.ai/artifact/Y1mG5zfCRTt3GtkGXDhC85).

## Ground rules

These come from decisions already made, and every idea below keeps to them.

- **Small mind, room to grow.** The creature does not need to be smart. Teaching should make growth visible, not make it clever.
- **No definition of good.** A pat or poke marks one thought and means whatever the user wants more or less of.
- **It chooses.** The user can offer something. The creature decides whether to attend to it.
- **Only real senses.** It is never told anything it could not perceive.
- **Body first, words second.** A new interaction should work even if the creature says nothing.
- **Lasting change happens in sleep.** The day gathers material, and the night decides what stays.
- **Easy on the phone.** Every lesson is a few short bursts with rests between.

## New ways to interact

Ten interactions, grouped by what they are for. "In spec" means the pt1 spec already names it and it is not built yet. "New" means it is proposed here for the first time.

| Interaction | What the user does | What the creature does | Status |
| --- | --- | --- | --- |
| **Naming** | While it looks at a floor item, says one word for it | Tries the word back, sometimes wrongly. The user pats or pokes the try | In spec |
| **Why?** | Double-taps a thought | Gives one more fragment about the same thing | In spec |
| **Correction** | Answers a thought with "no, ..." in the talk box | Flinches, then tries again. The pair is saved together | In spec |
| **It asks** | Answers, or ignores it | When curiosity is high, asks about a floor item: "ocean? what?" | In spec |
| **Yes or no** | Asks a question it could know: "ocean wet?" | Answers yes, no, or a shrug. The user marks it right or wrong | In spec, as the guessing game |
| **Remember?** | Asks what happened yesterday | Answers from what it kept overnight, and can be wrong | In spec |
| **Bedtime review** | At tuck-in, pats or pokes three thoughts it replays from the day | Replays them one by one, then sleeps | New |
| **Stroking** | Drags a finger slowly across it | Leans into it and calms. Stress falls. This is comfort, never a reward | New |
| **Peekaboo** | Covers and uncovers the phone | Startles at the dark the first times, then starts to expect the light | New |
| **Hand feeding** | Drags an item from the floor onto it | Looks at it now if it is curious enough, or pushes it away | New |

Two further ideas are held back until a technical check. Showing it a photo needs a small model that can see, which is not confirmed for the 2B Qwen in llama.cpp on the phone. Tapping a rhythm for it to chirp back needs timing code and teaches little, so it is a toy for later.

The morning dream stays as the pt1 spec describes it.

## How teaching works

Teaching changes the creature in three layers, from the fastest and cheapest to the slowest. The first two can run on the phone alone. Only the third needs the PC.

| Layer | What changes | Where it runs | When the user would notice |
| --- | --- | --- | --- |
| **1. Words** | Which words it knows and may use | Phone only | Within 1 to 3 days |
| **2. Beliefs** | Small facts it holds, such as "ocean is wet" | Phone first, PC judges later | Within about a week |
| **3. Behaviour** | How it tends to think and react: the nightly adapter | PC at night | After 1 to 2 weeks |

The timings are estimates to check in play.

### Layer 1: the word book

The creature keeps a list of words it knows. This layer is new in this spec, and it is the quickest way to see growth.

- **Hearing.** Every word the user drops in or says becomes a candidate word.
- **Keeping.** At night a candidate is kept if it was used in a patted thought, taught in the naming game, or heard on three different days. A word used in a poked thought loses one count.
- **Using.** Kept words are given to it as "words you know" each time it thinks. In the strict version it can only speak known words plus its baby sounds, such as "mm", "oh" and "eep".
- **Seeing.** The science kit lists the word book with the day each word was kept.

The strict version uses the same grammar mechanism that already holds its speech to fragments, so it needs no training.

### Layer 2: beliefs

A belief is one short claim with the transcript entries that support it. This is the memory graph from the pt1 spec, started in its smallest form.

- **Sources.** Corrections, answers to its questions, and right or wrong marks in the yes-or-no game.
- **First version.** A plain list on the phone. One judge pass at night adds claims and never revises them, which is the fallback the pt1 spec already allows.
- **Later version.** The three-judge council on the PC, which can also revise and retract.
- **Using.** When it notices something, up to two matching beliefs are added to what it is told. The app already has this slot.

### Layer 3: behaviour

The nightly adapter is unchanged from the pt1 spec: patted thoughts count more, poked ones less, corrected pairs and game answers become training examples, and the drives set the night's budget. It should start only after layers 1 and 2 have produced several days of transcript to train on.

## What each interaction teaches

Every interaction leaves one kind of mark in the transcript, and each mark feeds one or more layers at night.

| Interaction | Mark in the transcript | Words | Beliefs | Behaviour |
| --- | --- | --- | --- | --- |
| Pat a thought | Thought tagged patted | Its words gain a count |  | Counts more |
| Poke a thought | Thought tagged poked | Its words lose a count |  | Counts less or is left out |
| Drop in or talk | The item or the words | New candidate words |  | Training text |
| Naming | Word, item, and whether the try was patted | Word kept that night | "this is called ..." | Right tries become examples |
| Why? | The thought and its follow-up |  |  | The pair, if patted |
| Correction | The thought, the "no", and the reason |  | A new claim, or a revision once the council exists | Trained with the corrected version |
| It asks | Its question and the user's answer | Candidate words | A new claim | The pair |
| Yes or no | The question, its answer, right or wrong |  | Right answers confirm a claim | Wrong ones trained with the right answer |
| Remember? | The question, its answer, right or wrong |  | Shows which beliefs held | Same as yes or no |
| Bedtime review | Three thoughts, each patted, poked or skipped | Same as pat and poke |  | The cleanest weights of the day |
| Stroking, peekaboo, hand feeding | The event and the drive change |  |  | None directly. They move the drives, which set the night's budget |

Stroking, peekaboo and hand feeding teach nothing by themselves on purpose. They are care and play, and they shape learning only through the drives.

## Suggested build order

Six steps, each playable by itself. Steps 1 to 4 need only the phone.

1. **Better marks.** Bedtime review, why?, and corrections saved as pairs. No learning yet, but every day now produces clean teaching material.
2. **The word book.** Candidate words, the nightly keep rule, the list in the science kit, and known words fed into its thinking. This is the first visible growth.
3. **Naming and asking.** The naming game and the creature's own questions, both feeding the word book.
4. **Beliefs on the phone.** The add-only belief list, the yes-or-no game and "remember?".
5. **The night on the PC.** The night package, the judge council and the adapter, as in pt1 spec steps 3 and 4.
6. **Dreams.** The morning dream and reactions to it.

Stroking, peekaboo and hand feeding are small and independent. Each can be added alongside any step.

## Choices for the user

Decided on 5 Dec 2026: the user chose the suggested answer for all seven, marked in green.

- [ ] **How strict is the word book?** Strict: it can only speak words it has been taught, plus baby sounds. Soft: taught words are favoured, and others still slip through. Suggested: strict, because it makes every taught word visible.
- [ ] **What does it know on day one?** Nothing but baby sounds, or a starter set of about 30 simple words such as "warm", "dark" and "more". Suggested: the starter set, so it is not mute for the first days.
- [ ] **Does the word limit still grow by one per night?** Version 2 does this by age alone. It could instead grow with the size of the word book. Suggested: keep it by age for now.
- [ ] **Phone-only learning first?** Build the word book and the belief list on the phone before any PC work. Suggested: yes.
- [ ] **Which interactions first?** Suggested: bedtime review, naming, and why?.
- [ ] **Is stroking comfort only?** Suggested: yes, so there is still no "good creature" button.
- [ ] **Should a kept word ever be lost?** For example after 14 days unused. Suggested: no forgetting in pt1.

One detail follows from the strict rule. The creature may also try the 12 words it has heard most recently, so that a new word can show up in a thought and be patted before it is kept.
