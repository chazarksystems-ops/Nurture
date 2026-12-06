package dev.nurture.pt1.life

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** What kind of moment a transcript entry records. */
enum class EntryKind { THOUGHT, ITEM, TALK_IN, TALK_OUT, PAT, POKE, WANT, TUCK_IN, WAKE, NOTE, TOUCH, SHAKE, WHY, CORRECTION, NAMING,
    /** Something it did with its body instead of a word. Its ref is "sign:situation|sign". */
    SIGN,
    /** Its body came against a thing in the tank. Its ref is the thing id. */
    CONTACT,
    /** The tank was tipped or rocked. */
    MOTION }

data class Entry(
    val seq: Long,
    val timeMs: Long,
    val kind: EntryKind,
    val text: String,
    /** Hash of the entry this one is about (for pats, pokes, replies). */
    val ref: String?,
    val drives: JSONObject,
    val prevHash: String,
    val hash: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("seq", seq).put("t", timeMs).put("kind", kind.name).put("text", text)
        .put("ref", ref ?: JSONObject.NULL).put("drives", drives)
        .put("prev", prevHash).put("hash", hash)

    companion object {
        fun fromJson(o: JSONObject) = Entry(
            seq = o.getLong("seq"), timeMs = o.getLong("t"), kind = EntryKind.valueOf(o.getString("kind")),
            text = o.getString("text"), ref = if (o.isNull("ref")) null else o.getString("ref"),
            drives = o.getJSONObject("drives"), prevHash = o.getString("prev"), hash = o.getString("hash"),
        )
    }
}

/**
 * Append-only, hash-chained log of everything that happens. The night's judges
 * cite entries by hash, and a broken chain shows the file was edited.
 * Stored as one JSON object per line in the app's private files folder.
 */
class Transcript(private val file: File) {
    private val recent = ArrayDeque<Entry>()
    private var lastHash = "genesis"
    private var nextSeq = 0L

    init {
        if (file.exists()) {
            file.forEachLine { line ->
                if (line.isNotBlank()) {
                    runCatching { Entry.fromJson(JSONObject(line)) }.getOrNull()?.let { remember(it) }
                }
            }
        }
    }

    @Synchronized
    fun append(kind: EntryKind, text: String, drives: Drives, ref: String? = null): Entry {
        val now = System.currentTimeMillis()
        val snap = drives.snapshot()
        val body = listOf(nextSeq, now, kind.name, text, ref ?: "", snap.toString(), lastHash).joinToString("\u001F")
        val e = Entry(nextSeq, now, kind, text, ref, snap, lastHash, sha256(body))
        file.appendText(e.toJson().toString() + "\n")
        remember(e)
        return e
    }

    @Synchronized
    fun recent(n: Int): List<Entry> = recent.toList().takeLast(n)

    @Synchronized
    fun find(hash: String): Entry? = recent.lastOrNull { it.hash == hash }

    val path: String get() = file.absolutePath

    private fun remember(e: Entry) {
        recent.addLast(e)
        while (recent.size > 500) recent.removeFirst()
        lastHash = e.hash
        nextSeq = e.seq + 1
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
