# Ink body

The whole creature is made of fluid. There is no drawn head or orb: its head, tail
and face are formed from the ink in a small 2D fluid tank behind the terrarium. Each
step the ink is drawn a little toward the creature's form while the water keeps tearing
at it and carrying it off, so the body is always moving ink. Its eyes and mouth are
gaps where the ink is taken away. Ink that strays further than
`INK_REACH` body sizes from the form fades quickly, so the silhouette stays a ghost's:
close wisps and a curl where the tail meets the ground, with no plume across the tank.
Ported pass for pass from the user's Ink-Water browser tank (stable fluids on a
staggered grid, MacCormack advection, vorticity confinement, multigrid pressure,
depth shading), rewritten for OpenGL ES 3.0.

## How it fits

- `ui/ink/InkSim.kt`: the solver and its draw pass. `ui/ink/InkShaders.kt`: the GLSL ES 3.00 programs.
- `ui/ink/InkView.kt`: a `GLSurfaceView` behind the terrarium. Runs the tank at most 60 fps awake and 30 asleep, with fixed steps (1/120 s awake, 1/60 s asleep).
- `ui/ink/InkInput.kt`: what the terrarium hands the tank each frame (where the creature is, its tail joints, colour, drives) plus one-off splats.
- `ui/TerrariumView.kt`: with the tank on it draws no background and no body, it publishes the creature's form and face to the tank, turns some movements into puffs and swirls, and lets a finger stir the water.

## What drives what (starting guesses, all in `Settings.kt`)

| Creature | Water |
|---|---|
| Energy | How dense its body is and how strongly ink streams down through it |
| Stress | More swirl, a more ragged edge, the ink turns buoyant and rises off it |
| Loneliness, tiredness | The smoke fades faster and thins out |
| Asleep | It thins, slumps and pools on the floor, the water goes still |
| Moving | Its body pushes the water aside |
| Startle, flinch | A puff outward |
| Happy, excited | A swirl around it |
| Yawn | A slow cloud upward |
| Age in full nights | The grid gets finer: low at birth, medium at 3, high at 7, ultra at 14 |

The visuals are not learning and are kept out of the event log: GPU results can differ between runs and phones.

## The Kit

Shows the tank's state, grid, frame rate and work per frame. Buttons turn the ink body off (back to the shader ghost), switch the look between smoke (light in a dark tank) and ink (dark ink in pale water), and clear the water. The 1-hour heat test runs with the tank on.

## Checked so far

- Every shader compiled and ran in headless Chromium WebGL2 with the same strings, driven by a JavaScript copy of the step order and the pouring code. Previews were taken for calm, stressed, asleep and the ink look.
- All app Kotlin type-checks against the Android API (Robolectric's android-all 16), with no errors.
- Not checked: a real Android build, the look on a phone, frame time, heat and battery.

If the phone has no half-float render targets or a shader fails to compile, the app logs why, removes the tank and draws the shader ghost as before.
