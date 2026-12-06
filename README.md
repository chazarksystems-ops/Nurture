> **This is the `near-zero` branch.** The creature here has no language model: it is born knowing
> nothing and learns words, touch and babble from play. Start with
> [docs/near-zero/README.md](docs/near-zero/README.md). Everything below describes the LLM app on
> `main` and is only partly true on this branch (no model to load, no starter words).

# Nurture pt1: Android starter (build step 1, "Alive")

Version 3 (6 Dec 2026): it can now be taught. Version 2 reworked it to feel
like a creature instead of a chat.

One creature on the phone that thinks out loud in short bursts, takes in what
it is given, has the four drives from the pt1 spec, and logs the phone's heat
and battery while you play.

## Open it in Android Studio (Windows)

1. Unzip `nurture-pt1-android.zip` somewhere with a **short path**, such as
   `C:\dev\nurture-pt1`. Long Windows paths can break the native build.
2. Android Studio: **File > Open**, pick the `nurture-pt1` folder, and let
   Gradle sync. Accept any offer to install a missing SDK platform (Android 16, API 36).
3. **Tools > SDK Manager > SDK Tools**: tick **NDK (Side by side)** and
   **CMake**, then Apply. Sync again if Studio asks.
4. Plug in the S26 Ultra with USB debugging on, choose it in the device list,
   and press **Run**. The first build compiles llama.cpp and takes a few minutes.

The app runs straight away with a **stub mind** (canned thoughts), so you can
try the screen before any model is on the phone.

Stuck on the native build? Set `nurture.useLlama=false` in
`gradle.properties` and sync. That builds the app with the stub mind only.

## Give it a real mind

Get a 2B-class Qwen GGUF, for example `Qwen3.5-2B-Q4_K_M.gguf` from
`unsloth/Qwen3.5-2B-GGUF` on Hugging Face (about 1.3 GB). Then either:

- **In the app:** open **Kit > Load model…** and pick the file (copy it to
  the phone first). The app copies it into its models folder and loads it.
- **Over USB:** in Android Studio's **Device Explorer**, put it in
  `/sdcard/Android/data/dev.nurture.pt1/files/models/` and restart the app.

The status line under the terrarium shows which mind is running.

## The one-hour heat test

**Kit > Start 1-hour heat test** keeps the screen on and tags an hour of
readings as `heat-test`. Readings go every 15 seconds to
`/sdcard/Android/data/dev.nurture.pt1/files/telemetry/telemetry-YYYYMMDD.csv`
(battery %, battery temperature, current, thermal status, thermal headroom,
whether the creature was thinking, and the last burst's speed). Pull it with
Device Explorer and open it in a spreadsheet.

## A creature, not a chatbot

- **It is told only what it can really sense**, one thing at a time: its
  drives, the light (the phone's light sensor), warmth, being shaken, being
  touched, a thing on its floor, or what you said. Nothing else goes in, so it
  has nothing to make up.
- **Its words are a hard-limited fragment.** A grammar holds the model to a
  few small lowercase words ("ocean? big... wet?"). It starts at 4 words and
  gains one per full night of sleep, up to 12.
- **About half its idle moments have no words**, only a movement and a small
  sound. Those cost no model time at all.
- **It never repeats itself.** A thought that matches a recent one is dropped
  and it just looks about instead.
- **The body does the talking.** It wanders, breathes, blinks, looks at what
  it attends to, perks up the instant something happens, then hops, tilts,
  droops or flinches when the thought lands. Energy is brightness, loneliness
  cools its colour, stress reddens it and makes it tremble.
- Its voice comes from the example lines at the bottom of `life/Creature.kt`.
  Edit those to change how it talks.

## Teaching it (version 3)

- **Word book.** It can only say the words it knows: about 30 starter words,
  its baby sounds, and the 12 words it has heard most recently from you.
  Overnight a heard word is kept if you patted a thought that used it, taught
  it in the naming game, or said it on three different days. See them in **Kit**.
- **Naming.** Tap a thing on the floor and give one word for it. It tries the
  word. Pat the try and the word is kept that night.
- **Why?** Double-tap a thought and it says a little more about it.
- **Correction.** Start a Talk message with "no" just after it speaks. It
  flinches and tries again, and the pair is saved together.
- **Bedtime review.** Tuck in, and it replays up to three of the day's
  thoughts. Pat, poke, or let each pass. Then it sleeps.
- A night counts once it has slept 6 hours (`FULL_NIGHT_HOURS` in
  `Settings.kt`). Lower that number to test the overnight keeping quickly.

## Playing with it

- **Tap a thought** to pat it (it waits a moment to see if you double-tap). **Press and hold** to poke it (it pops).
- **Tap the creature** to touch it. It feels it; this is not a reward.
- **Shake the phone** and it startles.
- Thoughts float up and fade after 14 seconds. The full record is in **Kit**.
- **Tap the status line** to mute or unmute its sounds.

## How it thinks

- A burst is now a handful of tokens, then 30 seconds of rest. Rest is three
  times longer when the phone reports any thermal throttling. Thinking pauses
  completely at "severe".
- No thinking while the app is closed. The screen redraws at about 30 frames
  a second (8 asleep) to stay easy on the battery.
- Model on the CPU only (4 threads), so the GPU stays free for the screen.
- Every number is in `Settings.kt`.

## What is where

| Path | What |
| --- | --- |
| `app/src/main/java/dev/nurture/pt1/Settings.kt` | Every tunable number (spec drive values, burst size, rest time) |
| `life/Creature.kt` | The creature: burst-and-rest loop, feeding, talking, tuck-in, wants |
| `life/Drives.kt` | Energy, curiosity, social need, stress on the wall clock; hibernation after 3 days |
| `life/Transcript.kt` | Append-only, hash-chained log of everything (`files/transcript.jsonl`) |
| `brain/` | `Brain` interface, `LlamaBrain` (llama.cpp), `StubBrain` (no model) |
| `memory/MemoryGraph.kt` | Belief store **interface plus a stub**. The real graph store is still open |
| `telemetry/TelemetryLogger.kt` | Heat and battery CSV |
| `body/` | `Expression` (its movements), `Voice` (synthesized chirps), `Senses` (light, shaking) |
| `brain/CreatureSpeech.kt` | The fragment grammar, clean-up and repeat check |
| `ui/TerrariumView.kt` | Draws the creature's body and movements, floating thoughts, floor |
| `app/src/main/cpp/` | JNI bridge to llama.cpp, including LoRA adapter loading for build step 4 |
| `third_party/llama.cpp/` | llama.cpp tag b13023, trimmed to the CPU backend |

## Choices made for you (change freely)

- **Stack:** plain Kotlin with Android Views built in code. No Compose, no
  XML layouts, one library (kotlinx-coroutines).
- **Graph store:** stubbed behind `MemoryGraph` until build step 3 picks one.
- **Qwen reasoning:** `SUPPRESS_REASONING` adds an empty think block so
  bursts stay short. Turn it off if the model's replies look odd.
- **Growing words:** one more word per full night is my guess at the simplest
  "room to grow". Set `WORDS_PER_NIGHT = 0` to switch it off.
- **Interrupted night:** a night under 6 hours counts as interrupted. The
  spec doesn't set this number yet.

Not in this step: games, the night package to the PC, adapters, dreams.
The code marks where steps 3 to 5 plug in.

## Design docs

Specs, the GDD, the design deck and ghost body previews are in [docs/](docs/README.md).


## License

[PolyForm Noncommercial 1.0.0](LICENSE): free to use, copy, modify and share for any noncommercial purpose, including personal projects, research, hobby work and education. Commercial use is not allowed without separate permission. `third_party/llama.cpp` keeps its own MIT license.
