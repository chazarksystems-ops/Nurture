package dev.nurture.pt1

/**
 * Every tunable number in one place. Values marked "spec" come from the pt1
 * design spec and are starting values meant to be tuned from logged play.
 */
object Settings {
    // --- Near-zero arm (this branch): no model, it learns everything from play ---
    /** Rest between idle moments, in seconds. Short, because a moment costs almost nothing without a model. */
    const val ZERO_REST_SECONDS = 8L
    // --- Pacing of the first minutes, day and week (docs/near-zero/PACING.md). Starting guesses to tune. ---
    /** Seconds the creature takes to gather itself out of a faint cloud after the very first touch. */
    const val ARRIVAL_SECONDS = 25
    /** After it looks at you (or you touch it), words said within this many seconds are about you. */
    const val FACING_YOU_SECONDS = 8L
    /** The user counts as present for this long after a touch, a word or a thing. */
    const val ACTIVE_SECONDS = 30L
    /** Chance an idle moment brings a sign line while the user is away (about one a minute at 8 s rests). */
    const val IDLE_SIGN_AWAY_CHANCE = 0.13
    /** How long a glance (partial understanding) lasts, in milliseconds. */
    const val GLANCE_MS = 1800L
    /** A daytime tuck-in this long or longer is a nap: up to 2 understood words settle (once a day). */
    const val NAP_MINUTES = 30
    /** Its first few things ever are extra interesting to it. */
    const val EARLY_THINGS = 5
    const val EARLY_THING_NOVELTY = 0.5
    const val EARLY_THING_CURIOSITY = 1.5
    /** From this night on it has more signs to choose from (tilt, hop, wiggle join in). */
    const val SIGNS_WIDEN_AT_NIGHT = 4
    /** How long a milestone card stays up, in seconds. */
    const val CARD_SECONDS = 10L

    // --- Round 2 (docs/near-zero/LEARNING.md) ---
    /** Learning speed never falls below this share, however tired or tense it is. */
    const val LEARN_GAIN_FLOOR = 0.25
    /** A feeling this far from what it expected of a thing shows as a double take. */
    const val SURPRISE_SHOWS = 0.6
    /** After a new thing lands it looks to you about it for this long; your touch then is your cue. */
    const val REFERENCE_SECONDS = 6L
    /** How a cue feels to it, -1000..1000: a reassuring hold, two quick warning taps. */
    const val CUE_SOOTHE = 700L
    const val CUE_ALARM = -700L
    /** How a stir feels: a slow swirl is play, a hard flick startles. */
    const val STIR_SWIRL = 400L
    const val STIR_FLICK = -600L
    /** A drag through the water faster than this many view-heights a second is a flick. */
    const val STIR_FLICK_SPEED = 2.5f
    /** How long "Undo" stays up after a thing is taken out of the tank. */
    const val TAKE_OUT_UNDO_SECONDS = 6
    /** At most this many words of one Talk message reach it. */
    const val ZERO_WORDS_PER_TALK = 6
    /** A touch feels welcome when its wish for company is above this. */
    const val ZERO_TOUCH_WELCOME_ABOVE = 30.0
    /** Below this response strength it is bored of a repeated touch or shake (the fifth identical one in a row). */
    const val ZERO_BORED_BELOW = 0.25
    /** A like or a fear this strong shows in its body when it looks at the thing. */
    const val ZERO_FEELING_SHOWS = 0.3
    // The learning rates and thresholds themselves live in the :zero module (Params).

    // --- Ink body: the whole creature is formed from the fluid in a small tank (OpenGL ES 3.0) ---
    // Ported from the user's Ink-Water tank. Every number here is a starting guess to tune by eye.
    /** On by default; the Kit can turn it off. Falls back to the shader tail if the phone cannot run it. */
    const val INK_ON_BY_DEFAULT = true
    /** The tank's grid grows finer with age: low, medium, high, ultra from these many full nights. */
    val INK_DETAIL_AT_NIGHTS = intArrayOf(0, 3, 7, 14)
    const val INK_FPS_AWAKE = 60
    const val INK_FPS_ASLEEP = 30
    /** How dense the ink of its body is (1 = default). */
    const val INK_BODY = 1.0f
    /** How fast the ink is drawn back to its form, per second. Lower = looser and more torn, higher = more solid. */
    const val INK_FORM_RATE = 9f
    /** How far loose ink may drift from its form, in body sizes, before it fades. Small = a tight ghost silhouette. */
    const val INK_REACH = 0.9f
    /** How fast ink beyond that reach fades, per second. */
    const val INK_FAR_FADE = 6f
    /** Strength of the current that streams down through its body and tail (1 = default). */
    const val INK_PUSH = 1.0f
    /** How fast the smoke fades, per second, before loneliness and tiredness add to it. */
    const val INK_FADE = 0.6f
    /** How strongly its moving body pushes the water. */
    const val INK_STIR = 0.08f
    /** Weight of the smoke: > 0 sinks, < 0 rises. Calm it trails down, stressed it rises, asleep it settles. */
    const val INK_SINK_CALM = 14f
    const val INK_SINK_STRESSED = -30f
    const val INK_SINK_ASLEEP = 30f
    const val INK_SMOKE_DENSITY = 1.6f
    const val INK_INK_DENSITY = 3.4f
    /** Depth shading (0 = flat). */
    const val INK_SHADE = 1.0f

    // --- The tank as a place: things in the water, light, tilt. Starting guesses, tune by eye. ---
    /** Size of a thing on the floor as a share of the creature's size: small, big, and unset. */
    const val TANK_THING_SMALL = 0.32f
    const val TANK_THING_BIG = 0.55f
    const val TANK_THING_PLAIN = 0.4f
    /** How much a soft thing slows the water passing through it, per step (0 = not at all, 1 = a wall). */
    const val TANK_SOFT_DRAG = 0.12f
    /** Warm water rising off a glowing thing, and how far its light reaches (in its own sizes). */
    const val TANK_GLOW_RISE = 0.6f
    const val TANK_GLOW_REACH = 3.5f
    /** How fast a round thing rolls when the phone is tipped, in tank heights per second squared at full tilt. */
    const val TANK_ROLL = 1.6f
    /** Tilt below this (share of gravity across the screen) is ignored, so a phone held a bit crooked does nothing. */
    const val TANK_TILT_DEADZONE = 0.07f
    /** How hard a change of tilt sloshes the water. */
    const val TANK_SLOSH = 0.9f
    /** Seconds for the tank's light to follow the room, and for dusk and dawn at bedtime and waking. */
    const val TANK_LIGHT_SECONDS = 20f
    const val TANK_DUSK_SECONDS = 60f
    /** Seconds before it can feel the same thing against its body again. */
    const val TANK_CONTACT_SECONDS = 15
    /** How a touch against a thing feels in the body, -1000..1000. Spiky pricks; soft is a comfort when tired or tense. */
    const val TANK_PRICK = -400L
    const val TANK_SOFT_COMFORT = 350L
    const val TANK_SOFT_PLAIN = 150L

    // --- A creature, not a chatbot (the LLM arm on main; mostly unused on this branch) ---
    /** Words it can string together when newborn. Enforced by a grammar, not by asking nicely. */
    const val WORDS_AT_BIRTH = 4
    /** Words gained per full night of sleep: the simplest "room to grow". 0 turns growth off. */
    const val WORDS_PER_NIGHT = 1
    const val WORDS_MAX = 12
    /** Strict word book: it can only say words it knows, plus the few it is trying. */
    const val STRICT_WORDS = true
    /** How many recently heard words it may try before they are kept. */
    const val TRY_WORDS = 12
    /** A word heard on this many different days is kept even if never patted. */
    const val DAYS_HEARD_TO_KEEP = 3
    /** Bedtime review: how many of the day's thoughts it replays at tuck-in, and how long each waits. */
    const val REVIEW_THOUGHTS = 3
    const val REVIEW_SECONDS = 8L
    /** Share of idle moments where it only moves and makes a sound, with no words and no model. */
    const val WORDLESS_CHANCE = 0.5
    /** How long a thought floats on screen before it fades, in seconds. */
    const val BUBBLE_SECONDS = 14L
    /** Its little noises. Tap the status line in the app to mute. */
    const val SOUND_ON_BY_DEFAULT = true

    // --- Thinking in bursts (keeps the phone well away from its limits) ---
    /** Rest between idle thoughts, in seconds. */
    const val REST_SECONDS = 30L
    /** Rest is multiplied by this when the phone reports light/moderate thermal throttling. */
    const val WARM_REST_MULTIPLIER = 3L
    /** At or above this PowerManager thermal status, idle thinking pauses entirely (3 = SEVERE). */
    const val PAUSE_AT_THERMAL_STATUS = 3

    // --- Model runtime ---
    const val CONTEXT_TOKENS = 2048
    /** CPU threads for the model. Fewer threads = less heat, slower thoughts. */
    const val THREADS = 4
    const val TEMPERATURE = 1.0f
    const val TOP_P = 0.95f
    /** Qwen3.x: skip the hidden reasoning block so bursts stay short. */
    const val SUPPRESS_REASONING = true
    /** File name the app looks for in its models folder. Any .gguf there also works. */
    const val MODEL_FILE_NAME = "creature.gguf"

    // --- Telemetry ---
    const val TELEMETRY_INTERVAL_SECONDS = 15L
    const val HEAT_TEST_MINUTES = 60L

    // --- Drives (spec) ---
    const val ENERGY_START = 80.0
    const val CURIOSITY_START = 50.0
    const val SOCIAL_START = 35.0
    const val STRESS_START = 0.0

    const val ENERGY_FALL_PER_WAKING_HOUR = 4.0
    const val ENERGY_RISE_PER_SLEEPING_HOUR = 8.0
    const val CURIOSITY_FALL_PER_HOUR = 3.0
    const val SOCIAL_RISE_PER_WAKING_HOUR = 5.0
    const val STRESS_RISE_PER_HOUR = 2.0
    const val STRESS_WHEN_ENERGY_BELOW = 20.0
    const val STRESS_WHEN_SOCIAL_ABOVE = 80.0

    const val FEED_ENERGY = 15.0
    const val FEED_REPEAT_ENERGY = 3.0
    const val FEED_NEW_CURIOSITY = 10.0
    const val TALK_SOCIAL_DROP = 30.0
    const val GAME_STRESS_DROP = 15.0
    const val FULL_NIGHT_STRESS_DROP = 20.0
    const val INTERRUPTED_NIGHT_STRESS = 10.0
    /** A night shorter than this counts as interrupted. Not in the spec yet: a guess. */
    const val FULL_NIGHT_HOURS = 6.0

    const val SOCIAL_WANT_THRESHOLD = 70.0
    const val ENERGY_NO_TRAINING_BELOW = 30.0
    const val STRESS_HALVES_LEARNING_ABOVE = 60.0
    const val HIBERNATE_AFTER_HOURS = 72.0
}
