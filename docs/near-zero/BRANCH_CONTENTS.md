# What the near-zero branch holds

This branch is the single place all work converges before the V4 review and
planning stage. Checked on 6 Dec 2026 against every earlier copy of the work.

## In the branch

| Work | Where | State |
|---|---|---|
| pt1 app, versions 1 to 3 (drives, senses, transcript, telemetry, terrarium) | `app/` | From `main`. Versions 1 and 2 were run on a phone |
| Teaching work from version 3 (word book, naming, why, correction, bedtime review) | `app/.../life/WordBook.kt`, `brain/`, specs | From `main`, including two later fixes. The word book and the LLM path are in the tree but not used on this branch |
| Ghost body (shader head, rope tail, sparks) | `app/.../ui/GhostBody.kt`, `ui/TerrariumView.kt` | From `main`, identical to the last version made. Never compiled or seen on a phone |
| Near-zero learner (event log, word ledger, touch, babble, sleep settling) | `zero/` | 25 tests pass. Compiled and run headless only |
| Log integrity: format numbers, creature identity and anchor, taking a lesson back, held still when it cannot save; layered body expressions | `zero/EventLog.kt`, `zero/Learner.kt`, `app/.../life/Creature.kt`, `body/ExpressionLayers.kt`, `MainActivity.kt`, `docs/near-zero/LOG_INTEGRITY.md` | Learner side tested. App side type-checked only |
| Words can be lost again; things with properties; likes and fears | `zero/`, `app/.../life/Creature.kt`, `life/Things.kt`, `MainActivity.kt` | Learner tested. App side never compiled |
| Ink body: the whole creature formed from fluid in a small tank (OpenGL ES 3.0, ported from the user's Ink-Water tank) | `app/.../ui/ink/`, `docs/near-zero/INK_BODY.md` | Shaders checked in WebGL2; Kotlin type-checked against the Android API. Never run on a phone |
| Asset toolchain: tank assets built from text cards, checked, and previewed in the real tank shader | `tools/asset/`, `assets/tank/shapes.json` | Runs in the cloud (shader, SVG and Blender generators). The app cannot load the assets yet |
| Headless pilot and its receipt | `zero/.../pilot/`, `docs/near-zero/pilot-receipt.md` | Exploratory run, no thresholds frozen |
| Design overview, GDD, pt1 design spec, interaction and teaching spec | `docs/design/`, `docs/specs/` | From `main` |
| License (PolyForm Noncommercial 1.0.0) | `LICENSE` | From `main` |

`main` has nothing this branch lacks: the branch is `main` plus the commits above.

## Not in the branch, on purpose

- The research notes and their reviews. They live in a separate private repository.
- The design review and plan document, which is not a repository file.

## Before the V4 build

1. Nothing on the Android side of this branch has been built with the Android SDK since the learner went in. All app Kotlin was type-checked in the cloud against the Android API (Robolectric's android-all 16 jar) with no errors, which is not a real build. A first build on a PC is the first check.
2. The ghost body and the ink body combine: with the ink body on (the default), the whole creature is formed from the fluid and the shader is not used; with it off, or on a phone that cannot run it, the shader draws the whole ghost. V4 planning can still choose one.
3. The LLM code (`brain/`, `third_party/llama.cpp`, `WordBook.kt`) is unused here. Keep it as the comparison arm on `main`, or remove it from this branch.
4. Two logs run side by side: the old transcript and the new verified event log.
