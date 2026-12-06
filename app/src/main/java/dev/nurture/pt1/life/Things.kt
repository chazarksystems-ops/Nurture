package dev.nurture.pt1.life

/**
 * The properties a thing dropped into the terrarium can have. The names here
 * are for the person choosing them. The creature only ever gets the keys
 * ("hue:2", "soft:1"): it can tell them apart but is told nothing about them.
 */
object Things {
    val HUES = listOf("red", "orange", "yellow", "green", "blue", "purple")
    val SIZES = listOf("small", "big")
    val SHAPES = listOf("round", "spiky", "flat")

    /** Feature keys for the chosen properties. An index of -1 means "not set". */
    fun props(hue: Int, size: Int, shape: Int, glows: Boolean, soft: Boolean): List<String> = buildList {
        if (hue in HUES.indices) add("hue:$hue")
        if (size in SIZES.indices) add("size:$size")
        if (shape in SHAPES.indices) add("shape:$shape")
        if (glows) add("glow:1")
        if (soft) add("soft:1")
    }

    /** The properties in words, for the floor label and the science kit. */
    fun describe(props: List<String>): String = props.mapNotNull { p ->
        val (kind, value) = p.split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: -1) }
        when (kind) {
            "hue" -> HUES.getOrNull(value)
            "size" -> SIZES.getOrNull(value)
            "shape" -> SHAPES.getOrNull(value)
            "glow" -> "glowing"
            "soft" -> "soft"
            else -> null
        }
    }.joinToString(" ")

    /** One feature key in words, such as "hue:4" to "blue". */
    fun describeKey(key: String): String = describe(listOf(key)).ifEmpty { key }
}
