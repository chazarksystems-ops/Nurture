package dev.nurture.pt1.body

/**
 * What the body can do. Most of what the creature "says" goes through these:
 * a movement plus a small sound, with or without words.
 */
enum class Expression(val glyph: String?) {
    /** Reflex: something just happened (a voice, a new thing). Eyes widen, leans in. */
    PERK("!"),
    /** Reflex: the phone was shaken or moved hard. */
    STARTLE("!!"),
    /** Reflex: touched. Squishes. */
    SQUISH(null),
    /** A plain small thought. */
    BLIP(null),
    /** A thought that ended in a question. Tilts. */
    CURIOUS("?"),
    /** A thought that ended in "!". Hops. */
    EXCITED(null),
    /** A trailing-off thought, or lonely. Sinks. */
    DROOP("…"),
    /** A thought of its was patted. Wiggles. */
    HAPPY("♪"),
    /** A thought of its was poked. Flinches. */
    FLINCH(null),
    /** Tired. */
    YAWN("z"),
    /** Wordless looking about. */
    LOOK(null);

    companion object {
        /** Read the body's reaction off the thought itself: the "realization" beat. */
        fun fromThought(text: String): Expression = when {
            text.trimEnd().endsWith("?") -> CURIOUS
            text.trimEnd().endsWith("...") -> DROOP
            text.contains("!") -> EXCITED
            text.contains("?") -> CURIOUS
            text.contains("...") -> DROOP
            else -> BLIP
        }
    }
}
