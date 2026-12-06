package dev.nurture.zero

/** SplitMix64: a tiny seeded generator, so a run can be repeated exactly from its seed. */
class Rng(seed: Long) {
    private var x = seed
    fun nextLong(): Long {
        x += -0x61c8864680b583ebL
        var z = x
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }
    /** Uniform in [0, 1). */
    fun nextDouble(): Double = (nextLong() ushr 11) * (1.0 / (1L shl 53))
    fun nextInt(bound: Int): Int = (nextDouble() * bound).toInt().coerceAtMost(bound - 1)
    fun <T> pick(list: List<T>): T = list[nextInt(list.size)]
    fun <T> shuffled(list: List<T>): List<T> {
        val a = list.toMutableList()
        for (i in a.size - 1 downTo 1) { val j = nextInt(i + 1); val t = a[i]; a[i] = a[j]; a[j] = t }
        return a
    }
}
