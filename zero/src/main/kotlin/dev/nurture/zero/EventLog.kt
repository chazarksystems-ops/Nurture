package dev.nurture.zero

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * One thing that happened. [hash] is SHA-256 over the canonical JSON of
 * {seq, t, type, data, prev}, so each event seals the one before it.
 */
data class Event(
    val seq: Long,
    /** Wall-clock milliseconds. The learner reads time only from here. */
    val t: Long,
    val type: String,
    val data: Map<String, Any?>,
    val prev: String,
    val hash: String,
) {
    fun line(): String = Canon.encode(mapOf("seq" to seq, "t" to t, "type" to type, "data" to data, "prev" to prev, "hash" to hash))

    fun str(key: String): String? = data[key] as? String
    fun num(key: String): Long? = (data[key] as? Number)?.toLong()
    @Suppress("UNCHECKED_CAST")
    fun strs(key: String): List<String> = (data[key] as? List<*>)?.filterIsInstance<String>() ?: emptyList()

    companion object {
        const val GENESIS = "genesis"

        fun digest(seq: Long, t: Long, type: String, data: Map<String, Any?>, prev: String): String =
            Canon.sha256(Canon.encode(mapOf("seq" to seq, "t" to t, "type" to type, "data" to data, "prev" to prev)))

        fun make(seq: Long, t: Long, type: String, data: Map<String, Any?>, prev: String) =
            Event(seq, t, type, data, prev, digest(seq, t, type, data, prev))
    }
}

/** The log does not check out. Never swallowed: the caller decides what to do. */
class LogCorrupt(val lineNo: Int, why: String) : Exception("Event log line $lineNo: $why")

/**
 * Append-only, hash-chained event log: the creature's one source of truth.
 * Every table the learner keeps is a cache that replaying this file rebuilds.
 *
 * Opening verifies the whole chain (sequence, link and hash of every line)
 * and throws [LogCorrupt] if anything is off. The one thing it repairs is a
 * torn last line from a crash mid-write: that event was never acknowledged,
 * so it is cut off and [tornTail] is set.
 *
 * A hash proves the file has not changed since it was written. It says
 * nothing about whether what was written is true.
 */
class EventLog private constructor(private val file: File?) {
    private var out: FileOutputStream? = null
    var head: String = Event.GENESIS
        private set
    var nextSeq: Long = 0
        private set
    var tornTail: Boolean = false
        private set

    @Synchronized
    fun append(t: Long, type: String, data: Map<String, Any?> = emptyMap()): Event {
        val e = Event.make(nextSeq, t, type, data, head)
        if (file != null) {
            val stream = out ?: FileOutputStream(file, true).also { out = it }
            stream.write((e.line() + "\n").toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()   // on disk before the learner is allowed to change
        }
        head = e.hash
        nextSeq = e.seq + 1
        return e
    }

    @Synchronized
    fun close() { out?.close(); out = null }

    val path: String? get() = file?.absolutePath

    companion object {
        /** A log that lives only in memory, for headless runs and tests. */
        fun memory(): EventLog = EventLog(null)

        /** Opens (or starts) the log at [file], verifying it and handing each event to [replay] in order. */
        fun open(file: File, replay: (Event) -> Unit = {}): EventLog {
            val log = EventLog(file)
            if (!file.exists()) { file.parentFile?.mkdirs(); return log }
            val bytes = file.readBytes()
            var keep = bytes.size
            if (bytes.isNotEmpty() && bytes.last() != '\n'.code.toByte()) {
                keep = bytes.lastIndexOf('\n'.code.toByte()) + 1
                log.tornTail = true
            }
            var lineNo = 0
            String(bytes, 0, keep, Charsets.UTF_8).lineSequence().forEach { line ->
                lineNo++
                if (line.isEmpty()) return@forEach
                val e = read(line, lineNo)
                if (e.seq != log.nextSeq) throw LogCorrupt(lineNo, "sequence ${e.seq}, expected ${log.nextSeq}")
                if (e.prev != log.head) throw LogCorrupt(lineNo, "does not link to the line before it")
                if (e.hash != Event.digest(e.seq, e.t, e.type, e.data, e.prev)) throw LogCorrupt(lineNo, "hash does not match its contents")
                log.head = e.hash
                log.nextSeq = e.seq + 1
                replay(e)
            }
            // Only now, with everything before it verified, cut the torn line off.
            if (log.tornTail) RandomAccessFile(file, "rw").use { it.setLength(keep.toLong()) }
            return log
        }

        /** Verifies a log without opening it for writing. Returns how many events it holds. */
        fun verify(file: File): Long {
            var n = 0L
            var head = Event.GENESIS
            var lineNo = 0
            file.forEachLine(Charsets.UTF_8) { line ->
                lineNo++
                if (line.isEmpty()) return@forEachLine
                val e = read(line, lineNo)
                if (e.seq != n) throw LogCorrupt(lineNo, "sequence ${e.seq}, expected $n")
                if (e.prev != head) throw LogCorrupt(lineNo, "does not link to the line before it")
                if (e.hash != Event.digest(e.seq, e.t, e.type, e.data, e.prev)) throw LogCorrupt(lineNo, "hash does not match its contents")
                head = e.hash
                n++
            }
            return n
        }

        @Suppress("UNCHECKED_CAST")
        private fun read(line: String, lineNo: Int): Event {
            val o = try { Canon.parse(line) as? Map<String, Any?> } catch (e: IllegalArgumentException) { throw LogCorrupt(lineNo, e.message ?: "not JSON") }
                ?: throw LogCorrupt(lineNo, "not an object")
            return try {
                Event(o["seq"] as Long, o["t"] as Long, o["type"] as String, o["data"] as Map<String, Any?>, o["prev"] as String, o["hash"] as String)
            } catch (e: RuntimeException) {
                throw LogCorrupt(lineNo, "missing or mistyped field")
            }
        }
    }
}
