package dev.nurture.pt1.memory

/**
 * The creature's beliefs. The real store is still an open choice
 * (Graphiti on a PC or an embedded store, see the pt1 spec, build step 3),
 * so pt1 codes against this interface and ships a stub.
 */
data class Belief(
    val id: String,
    val claim: String,
    /** Transcript entry hashes that support this claim. */
    val supportingEpisodes: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val retracted: Boolean = false,
)

/** A change the night's judges propose. Nothing is ever deleted: retract keeps the old belief. */
sealed class Proposal {
    data class Add(val claim: String, val episodes: List<String>) : Proposal()
    data class Revise(val beliefId: String, val newClaim: String, val opposingTheory: String, val episodes: List<String>) : Proposal()
    data class Retract(val beliefId: String, val opposingTheory: String, val episodes: List<String>) : Proposal()
}

interface MemoryGraph {
    fun beliefs(): List<Belief>
    /** Short list of beliefs relevant to a piece of text, for prompts. */
    fun recall(about: String, limit: Int = 5): List<Belief>
    /** Apply a proposal that has already passed the gate. */
    fun apply(proposal: Proposal): Boolean
}

/** Holds nothing yet. Swap in a real store at build step 3. */
class StubMemoryGraph : MemoryGraph {
    override fun beliefs(): List<Belief> = emptyList()
    override fun recall(about: String, limit: Int): List<Belief> = emptyList()
    override fun apply(proposal: Proposal): Boolean = false
}
