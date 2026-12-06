package dev.nurture.pt1.body

/**
 * Who owns the body at any moment. Expressions come from three layers, and a
 * lower layer never cuts a higher one short:
 *
 *  - REFLEX: the body answering something that just happened to it (a touch,
 *    a shake, a voice). Shown at once, always. The newest reflex wins.
 *  - REACTION: a feeling about what happened (pleased, curious, tired). If a
 *    reflex or another reaction is still playing, it waits its turn: one is
 *    kept, the newest, and shown when the body is free.
 *  - IDLE: small movements when nothing is going on. Dropped if the body is busy.
 *
 * This only decides what is shown and when. How an expression looks or sounds
 * stays with the renderer and the voice.
 */
class ExpressionLayers {
    enum class Layer(val holdMs: Long) { IDLE(500), REACTION(1100), REFLEX(450) }

    sealed interface Decision {
        /** Show it now. */
        data object Show : Decision
        /** Kept for later: ask [release] again after [waitMs]. */
        data class Held(val waitMs: Long) : Decision
        data object Dropped : Decision
    }

    private var current: Layer? = null
    private var busyUntilMs = 0L
    private var pending: Expression? = null

    @Synchronized
    fun request(e: Expression, nowMs: Long, layer: Layer = layerOf(e)): Decision {
        val busy = current != null && nowMs < busyUntilMs
        return when {
            !busy || layer == Layer.REFLEX -> { show(layer, nowMs); Decision.Show }
            layer == Layer.REACTION -> { pending = e; Decision.Held(busyUntilMs - nowMs) }
            else -> Decision.Dropped
        }
    }

    /** The held reaction, if the body is free for it now. Null if there is none or the body is busy again. */
    @Synchronized
    fun release(nowMs: Long): Expression? {
        val e = pending ?: return null
        if (current != null && nowMs < busyUntilMs) return null
        pending = null
        show(Layer.REACTION, nowMs)
        return e
    }

    /** How long until the body is free, 0 if it is free now. */
    @Synchronized
    fun busyFor(nowMs: Long): Long = if (current == null) 0 else (busyUntilMs - nowMs).coerceAtLeast(0)

    private fun show(layer: Layer, nowMs: Long) { current = layer; busyUntilMs = nowMs + layer.holdMs }

    companion object {
        fun layerOf(e: Expression): Layer = when (e) {
            Expression.PERK, Expression.STARTLE, Expression.SQUISH, Expression.FLINCH -> Layer.REFLEX
            Expression.CURIOUS, Expression.EXCITED, Expression.DROOP, Expression.HAPPY, Expression.YAWN -> Layer.REACTION
            Expression.BLIP, Expression.LOOK -> Layer.IDLE
        }
    }
}
