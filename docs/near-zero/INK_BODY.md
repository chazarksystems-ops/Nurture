# Ink body

The creature's tail is real smoke in a small 2D fluid tank behind the terrarium.
Ported pass for pass from the user's Ink-Water browser tank (stable fluids on a
staggered grid, MacCormack advection, vorticity confinement, multigrid pressure,
depth shading), rewritten for OpenGL ES 3.0.

## How it fits

- `ui/ink/InkSim.kt`: the solver and its draw pass. `ui/ink/InkShaders.kt`: the GLSL ES 3.00 programs.
- `ui/ink/InkView.kt`: a `GLSurfaceView` behind the terrarium. Runs the tank at most 60 fps awake and 30 asleep, with fixed steps (1/120 s awake, 1/60 s asleep).
- `ui/ink/InkInput.kt`: what the terrarium hands the tank each frame (where the creature is, its tail joints, colour, drives) plus one-off splats.
- `ui/TerrariumView.kt`: with the tank on it draws no background, the shader draws only the head, it publishes the creature to the tank, turns some movements into puffs and swirls, and lets a finger stir the water.

## What drives what (starting guesses, all in `Settings.kt`)

| Creature | Water |
|---|---|
| Energy | How much smoke it pours and how hard |
| Stress | More swirl, the smoke turns buoyant and rises |
| Loneliness, tiredness | The smoke fades faster and thins out |
| Asleep | Little smoke, it settles and pools, the water goes still |
| Moving | Its body pushes the water aside |
| Startle, flinch | A puff outward |
| Happy, excited | A swirl around it |
| Yawn | A slow cloud upward |
| Age in full nights | The grid gets finer: low at birth, medium at 3, high at 7, ultra at 14 |

The visuals are not learning and are kept out of the event log: GPU results can differ between runs and phones.

## The Kit

Shows the tank's state, grid, frame rate and work per frame. Buttons turn the ink body off (back to the shader tail), switch the look between smoke (light in a dark tank) and ink (dark ink in pale water), and clear the water. The 1-hour heat test runs with the tank on.

## Checked so far

- Every shader compiled and ran in headless Chromium WebGL2 with the same strings, driven by a JavaScript copy of the step order and the pouring code. Previews were taken for calm, stressed, asleep, the ink look and a higher grid.
- All app Kotlin type-checks against the Android API (Robolectric's android-all 16), with no errors.
- Not checked: a real Android build, the look on a phone, frame time, heat and battery.

If the phone has no half-float render targets or a shader fails to compile, the app logs why, removes the tank and draws the shader ghost as before.
