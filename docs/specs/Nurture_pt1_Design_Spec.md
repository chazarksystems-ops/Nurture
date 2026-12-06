# Nurture Prototype 1 (pt1) Design Spec

Dec 4, 2026 · user

## What pt1 is

Prototype 1 is one creature on the user's phone that thinks out loud, takes in what it is given, sleeps at night, and wakes changed by how it was treated. It exists to answer one question: can the user notice the creature changing because of the care it gets?

It is a personal toy with an emergent approach. The rules below are few and simple on purpose. Nothing in pt1 defines what a good creature is. What gets rewarded is up to the user, and the creature's character is whatever comes out.

The design is the play, care, and training set agreed on 4 Dec 2026. Background, sources, and alternatives are in [Nurture: Design Review and Full Design Plan](https://claude.ai/artifact/SkjHpwgLrf4FXGrDHqwnUr).

## The screen and a day

The main screen is a terrarium: the creature in a small space, its thoughts rising as bubbles, and whatever the user has dropped in lying around it. Talking is one thing to do there, not the whole screen.

The open question of watching versus talking is answered this way for pt1: watching and nudging is the default, and a talk box is always one tap away. This is an assumption to change if it plays badly.

### On screen

- **The creature.** An abstract organism in the spirit of Spore. On the phone it is a simple animated shape for now. The ghost body is a separate PC build, described under Body and expression.
- **Thought bubbles.** Its live thoughts, a few at a time.
- **The floor.** Items the user has dropped in and the creature has not yet finished with.
- **Three controls.** Drop something in, talk, tuck in.
- **A door to the science kit.** Transcript and current beliefs as plain lists.

### A day

1. **Morning.** The creature wakes and shows a dream. The user can react to it.
2. **During the day.** The creature thinks, explores what is on the floor, and leaves a note when it wants something. The user drops in at any time. No visit is required and nothing punishes a missed one.
3. **Evening.** A longer visit of 10 to 20 minutes: feed it something new, play a game, talk, react to its thoughts.
4. **Night.** The user tucks it in. The phone goes on its charger and the night's learning runs.

## Play

Play in pt1 is four activities, and every one of them leaves a mark in the transcript that the night can learn from.

| Activity | What the user does | What the creature does | What is recorded |
| --- | --- | --- | --- |
| Thought bubbles | Taps a bubble to pat it, poke it, or ask "why?" | Reacts at once, and answers a "why?" with its reasoning | The thought, tagged as patted, poked, or questioned |
| Terrarium | Drops in a note, a photo, a link, or a single word | Chooses what to look at based on curiosity, then thinks aloud about it | The item, and every thought it caused |
| Games | Starts a naming game, a guessing game, or "what do you remember about yesterday?" | Answers, and can be wrong | Each answer, marked right or wrong |
| Dreams | Reads the morning dream and reacts to parts of it | Shows a short remix of what it consolidated overnight | The dream, and the reactions as pats and pokes |

### Rules that keep it emergent

- The creature chooses what to attend to. The user can offer but not force.
- A pat or poke applies to a thought, never to the creature as a whole. There is no general "good creature" button.
- Pats and pokes carry no fixed meaning. They mark what the user wants more or less of, whatever that is.
- The creature may start things too. When curiosity is high it asks a question or picks up an old item again.

## Care

Care in pt1 is three acts: feeding, answering wants, and tucking in. Each moves one or more of the four drives, and the drives decide how the night's learning goes.

- **Feeding is reading.** Anything dropped into the terrarium is food. New material raises energy and curiosity. The same material again raises energy only a little and curiosity not at all.
- **Answering wants.** The creature shows no meters on the main screen. When a drive runs to an extreme it says so in its own words, as a bubble or a note. The user answers the want, not a number.
- **Tucking in.** Sleep starts when the user tucks it in, or at a set time if that is missed. Waking it before the night's work finishes leaves it groggy: that night's learning is cut short.

### Drives

The four drives run from 0 to 100 against the wall clock. These are starting values, to be tuned from logged play.

| Drive | Starts at | Over time | From care | What it does |
| --- | --- | --- | --- | --- |
| Energy | 80 | Falls 4 per waking hour, rises 8 per sleeping hour | Feeding adds 15 | Below 30 at bedtime, no weight training runs that night |
| Curiosity | 50 | Drifts down 3 per hour | New material adds 10 | High: explores the floor and asks questions. Sets how much the night favours new material |
| Social need | 20 | Rises 5 per waking hour | A conversation or a round of bubble taps lowers it by 30 | Above 70, the creature leaves a note asking for company |
| Stress | 0 | Rises 2 per hour while energy is under 20 or social need is over 80 | A game lowers it by 15, a full night by 20. An interrupted night adds 10 | Above 60, the night's learning rate is halved |

The creature cannot die in pt1. If it is left alone for more than three days it hibernates: drives freeze and no learning runs until the user returns. The three-day figure is a starting value.

## Training

All lasting change happens at night, in two tracks: beliefs change in the memory graph, and behaviour changes in a small adapter trained on the PC. The day only gathers material.

### What the day gathers

| Signal | Comes from | Used at night for |
| --- | --- | --- |
| Pat | A patted thought or dream fragment | Counts more in adapter training |
| Poke | A poked thought or dream fragment | Counts less, or is left out |
| Correction | "That's wrong, because..." in talk or after a "why?" | Becomes a revision proposal, with the reason as the opposing theory |
| Game result | A right or wrong answer | Right answers become training examples. Wrong ones are trained with the right answer |
| New material | Items fed into the terrarium | Source for new claims and for training text |
| Drive readings at bedtime | The four drives | Set the night's training budget, learning rate, and mix |

### The night, in order

1. **Package.** The phone bundles the day's transcript, tags, corrections, game results, and bedtime drive values, and sends it to the PC.
2. **Propose.** Three local models each read the package and write proposals for the memory graph, independently.
3. **Gate.** A proposal that only adds a claim passes with two votes. One that revises or retracts needs all three, a stated opposing theory, and supporting episodes that match the transcript by hash. Nothing is deleted. Rejected proposals are kept with each judge's reasoning.
4. **Train.** If bedtime energy was 30 or more, a LoRA adapter is trained from the previous night's adapter on the weighted transcript, mixed with a sample of older days. Stress above 60 halves the learning rate. Curiosity sets the share of new material.
5. **Dream.** A short dream is generated from the night's accepted claims and most-weighted spans.
6. **Return.** The updated graph, the new adapter, and the dream go back to the phone. The adapter is saved as that night's snapshot.
7. **Wake.** The creature loads the new adapter and shows the dream.

If the PC cannot be reached, the phone runs a single on-device judge that may add claims but not revise them, and no adapter is trained that night. If the user wakes the creature early, whichever steps have not finished are skipped.

## Body and expression

The creature's body is a ghost-like cloud of 3D Gaussian splats, moved at runtime by invisible modifiers. Its expressions come in two beats: a fast reflex, then a correction once the model has actually thought.

For now this layer is built for PC only, as its own track separate from the phone version. It has its own renderer and control software and can be driven by test signals or by a model running on the same machine. Joining it to the phone creature is a later step.

This is the user's concept from 5 Dec 2026. The reference image is a small white ghost with two dark eyes and a long wispy tail that breaks into glowing strands.

### Why it fits

- Splats are soft and semi-transparent, which suits a ghost and hides the hard edges splats are bad at.
- On the PC, the renderer, JEV, and a model can all run on one machine, so expressions need no network hop.
- The double take is honest. The reflex and the considered reaction are two real signals from two real systems, so the body shows what the creature is doing inside. That is the observability pillar in visual form.

### Two beats

| Beat | Driven by | When | What the body does |
| --- | --- | --- | --- |
| Reflex | JEV System 1 | Within about 50 ms of an input | Snaps toward a first expression |
| Thinking | Time the model has been generating | Until the model's reply is ready | Swirls and tightens, more the longer it thinks |
| Realization | The model's finished thought | On completion | Grows the first expression, or arrests briefly and reverses it |

The three are separate additive layers on one rest-pose cloud, so each can be tuned alone. Every splat keeps a position and velocity with spring damping, so a reversal re-targets mid-flight instead of resetting.

### Smallest version for pt1

1. **A procedural ghost.** Place the splats by rule, not by capture: a dense head, two dark eye clusters, and a tail of stretched splats. No training or multi-view renders are needed, and the body can later be generated from the creature's own state.
2. **A small cloud.** Start around 20,000 to 50,000 splats. This count is an estimate, and a desktop GPU can afford far more.
3. **Three poses and one holding pattern.** Neutral, pleased, and unhappy, with the splat-to-splat pairing between them computed offline, plus a curl-noise swirl for thinking.
4. **Drives on the body.** Energy sets brightness, curiosity sets how far the tail reaches, social need pulls it toward the screen, and stress roughens the edges.
5. **Later.** Bone or cage rigs, live optimal transport into arbitrary shapes, and morphing into symbols.

### Risks to check early

The first two risks apply only when the ghost later moves to the phone. On PC the open ones are the realization signal and where JEV runs.

- **Phone rendering.** Published work reaches [116 frames per second for a full scene on a Snapdragon 8 Gen 3](https://arxiv.org/html/2603.11531v1) by avoiding per-frame sorting. A small ghost on a newer chip should be well within reach, but a sorted renderer with moving transparent splats may pop.
- **Sharing the phone.** The model and the renderer run at the same time. Keeping the model off the GPU while the ghost is on screen avoids a fight for it.
- **Reading the realization.** The body needs a simple signal from the model's output, such as better, worse, or same. How that is extracted is open.
- **Where JEV runs.** Jev itself is a hosted service with no public weights, so every reflex would cross the internet. Proposed: a local decision model on the same machine through Ollama's systemone endpoint (Tev1 0.8B or Nimble 9B), with hosted Jev as a comparison. Plan for a reflex of about 100 ms, since no source confirms 50 ms.

## Scope, build steps, and open items

pt1 leaves out everything that does not help answer its one question.

| In pt1 | Left for later |
| --- | --- |
| One creature, no death, hibernation after long absence | Lifecycle stages, decline, death, capsules, lineage |
| Terrarium screen with thought bubbles, feeding, talk, tuck in | A procedurally generated Spore-like body |
| Naming, guessing, and memory games | Games the creature invents |
| Four drives with logged values | More drives, drive interactions |
| Memory graph, three-judge gate, list views of transcript and beliefs | Interactive graph view, learning traces, activation views |
| Nightly adapter training on the PC, one snapshot per night | Adapter training on the phone |
| Sleep by tuck-in or a set time | Sleep inferred from phone telemetry |
| All data on the user's own devices | Cloud reviewers |

### Build steps

Each step is usable on its own, so the creature is alive from step 1.

1. **Alive.** The terrarium screen, the on-device model thinking aloud into an append-only transcript, the talk box, and the four drives on the wall clock.
2. **Touchable.** Bubble taps, dropping items in, wants as notes, and the three games. Every signal is logged.
3. **Remembers.** The graph store, the proposal format, and the gate. Start with one judge on the PC, then go to three.
4. **Sleeps.** Tuck-in, the night package, adapter training on the PC, snapshots, and the return trip.
5. **Dreams.** The morning dream and reactions to it.
6. **The test.** Two weeks of daily use, then a blind comparison between last night's adapter and the one from seven nights earlier.

### Open items

These need the user's call or a quick technical check before the step that uses them.

- [ ] Base model. The creature is a small model on the phone, and it does not need to be smart. Proposed: a 2B-class Qwen model (Qwen3.5-2B, or Qwen3 1.7B as fallback), awaiting the user's yes. Needed for step 1.
- [ ] How the phone app is built. Proposed runtime: llama.cpp, which loads a separate adapter file beside an unchanged base model. The runtime must be able to load a new adapter each morning. Needed for step 1, and checked again before step 4.
- [ ] Which three local models sit on the council. Qwen4-35B-A3B and gpt-oss-120b are the first two candidates. Needed for step 3.
- [ ] Which graph store to use: Graphiti or an embedded store, as listed in the GDD. Needed for step 3.
- [ ] How the creature thinks when the app is closed. Proposed: short bursts of thought with rests between while the app is open, and a catch-up burst on opening, so the phone never generates continuously. Needed for step 1.
- [ ] Whether watching first, with talk one tap away, feels right once it is playable. Reviewed after step 2.
