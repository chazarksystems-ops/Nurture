# The tank as a place (bundle 1: things, light, tilt)

The things on the floor, the room's light and the phone's movement now reach the
water the creature is made of. This is the world, not the mind: nothing here is
counted as learning. What the creature learns from it goes through the learner's
existing events (attend, feel, sense) and the event log, as everything else does.

## Things in the water

- `ui/TankThings.kt` gives each thing on the floor a body from its properties:
  size (small, big), shape (round = a ball, spiky = a star, flat = a slab, unset = a
  pebble), colour, glow, soft. It stands on the floor in the water.
- The tank's solid mask is now drawn on the GPU each frame (`InkShaders.MASK`) from
  the floor band plus up to 8 things, so the water and the creature's ink flow
  around them and leave wakes. Soft things are not solid: they slow the water passing
  through them (mask green channel, `Settings.TANK_SOFT_DRAG`).
- Glowing things light the water around them (`DISPLAY` light pools, at most 4), and
  the light is caught brighter by smoke or ink near them. Warm water rises off them in
  a slow column.
- Where each thing rests is kept between visits (shared preferences "tank").

## Making, moving and taking out things

The Things button opens a sheet that shows the thing as it is chosen: shape, colour and size start filled in (the last ones used), with glow and soft as extras and an optional name for the person. Nothing is left "not set", so what lands is what was shown.

A thing can be carried with a finger: along the floor to put it somewhere else, or up above the dashed line to take it out. Press and hold a thing for the same choices as buttons ("Say a word for it", "Take it out"). After a take out, "Undo" stays up for a few seconds (`Settings.TAKE_OUT_UNDO_SECONDS`) and puts it back where it stood.

Taking a thing out changes the world only (`Creature.takeOut`, the floor list). No learner event is written: the creature keeps whatever it learned about the thing and its features. The tank holds `TankThings.ROOM` things; when it is full the Things button says so.

## Contact

When the creature's head or tail comes against a thing, the thing shivers and
`Creature.bumped` runs (once per contact, not again for 15 s per thing):

- It turns to the thing (`learner.attend(..., "contact")`).
- The touch is felt in the body, an innate signal like the feel of a pat:
  spiky pricks (`TANK_PRICK`, -400), soft is a comfort (+350 when tired or tense,
  +150 otherwise), anything else feels like nothing and teaches nothing.
  That goes to `learner.feel(..., "contact")`, so likes and fears come from contact
  too, and spread to things sharing a feature. The creature is never told "spiky".
- It drifts toward a thing it likes while looking at it, and keeps clear of things
  it fears (feelings past `ZERO_FEELING_SHOWS`), so a learned fear is visible.
- The transcript gets a `CONTACT` entry.

## Light

- The tank's back colour, floor and things follow the room's light (lux from the
  light sensor, log scale, smoothed over `TANK_LIGHT_SECONDS`). Unknown light counts as fairly bright.
- Bedtime brings a dusk over about `TANK_DUSK_SECONDS`, waking a dawn, instead of a jump.
- Glows show more in a dark room.
- Each change of the light word (dark, dim, bright, very bright) is logged as a bare
  stimulus `sense("light:<word>")` with its time, so a daily rhythm can be learned later
  (no hour bins are built yet).

## Tilt and rocking

- `Senses` now keeps which way is down across the screen (smoothed over about a second).
- Ink sinks toward whichever way is down (never upward), and a change of tilt sloshes the water.
- Round things roll (and turn as they roll), flat things slide only when tipped well
  over, spiky things dig in. Things bump off the walls and each other. Below
  `TANK_TILT_DEADZONE` nothing moves, so a phone held slightly crooked is still.
- Tipped well to one side, held: `sense("tilt")`. Gentle side-to-side swings, four in
  four seconds and not a shake: `sense("rock")`. Both habituate. Rocking when it is
  tired eases its stress a little and makes it yawn (innate). The transcript gets a `MOTION` entry.

## Checked so far

- All app Kotlin type-checks against the Android API (Robolectric android-all 16), with the :zero module.
- Every shader compiled and ran in headless Chrome WebGL2 (SwiftShader) with the same
  strings, in a JavaScript copy of the step order: things as solids, soft drag, light
  pools, tilted sinking and a slosh. Preview kept outside the repo.
- Not checked: a real Android build, the look and feel on a phone, frame time, heat
  and battery, how the tilt and rock thresholds feel in the hand.

## Cost (estimates)

One extra pass a frame at twice the water grid for the mask, one extra texture read
in the pressure gradient, and up to 4 light pools in the display. The accelerometer
and light sensor were already running. Things' physics is a few lines of CPU per frame.
