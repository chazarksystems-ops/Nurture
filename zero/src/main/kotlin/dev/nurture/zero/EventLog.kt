package dev.nurture.zero

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * How an event line is written and hashed. Every line carries its format
 * number, so a later change (another hash, another encoding) is a new number
 * beside the old lines, never a rewrite of them.
 *
 *  - 0: the first logs. No "v" on the line. SHA-256 over the canonical JSON
 *       of {seq, t, type, data, prev}.
 *  - 1: "v":1 on the line. SHA-256 over [DOMAIN_V1], a newline, then the
 *       canonical JSON of {v, seq, t, type, data, prev}. The label keeps an
 *       event hash from ever matching the hash of some other kind of record.
 */
object Format {
    const val CURRENT = 1
    const val HASH = "sha-256"
    const val CANON = "nurture.canon.v1"
    const val DOMAIN_V1 = "nurture.zero.event.v1"
    const val DOMAIN_ANCHOR = "nurture.zero.anchor.v1"
}

/**
 * One thing that happened. [hash] seals the event and, through [prev], every
 * event before it. [v] says which [Format] it was written in.
 */
data class Event(
    val seq: Long,
    /** Wall-clock milliseconds. The learner reads time only from here. */
    val t: Long,
    val type: String,
    val data: Map<String, Any?>,
    val prev: String,
    val hash: String,
    val v: Int = Format.CURRENT,
) {
    fun line(): String = Canon.encode(fields(v, seq, t, type, data, prev) + ("hash" to hash))

    fun str(key: String): String? = data[key] as? String
    fun num(key: String): Long? = (data[key] as? Number)?.toLong()
    @Suppress("UNCHECKED_CAST")
    fun strs(key: String): List<String> = (data[key] as? List<*>)?.filterIsInstance<String>() ?: emptyList()

    companion object {
        const val GENESIS = "genesis"

        private fun fields(v: Int, seq: Long, t: Long, type: String, data: Map<String, Any?>, prev: String): Map<String, Any?> {
            val m = mapOf("seq" to seq, "t" to t, "type" to type, "data" to data, "prev" to prev)
            return if (v == 0) m else m + ("v" to v)
        }

        /** Throws IllegalArgumentException for a format this code does not know. */
        fun digest(seq: Long, t: Long, type: String, data: Map<String, Any?>, prev: String, v: Int = Format.CURRENT): String = when (v) {
            0 -> Canon.sha256(Canon.encode(fields(0, seq, t, type, data, prev)))
            1 -> Canon.sha256(Format.DOMAIN_V1 + "\n" + Canon.encode(fields(1, seq, t, type, data, prev)))
            else -> throw IllegalArgumentException("unknown event format $v (written by a newer version?)")
        }

        fun make(seq: Long, t: Long, type: String, data: Map<String, Any?>, prev: String, v: Int = Format.CURRENT) =
            Event(seq, t, type, data, prev, digest(seq, t, type, data, prev, v), v)
    }
}

/** The log does not check out. Never swallowed: the caller decides what to do. */
class LogCorrupt(val lineNo: Int, why: String) : Exception("Event log line $lineNo: $why")

/**
 * The log on disk is not the one this creature was last writing: it is gone,
 * shorter than it was, or another creature's. Opening it would make an
 * existing creature look like a new one, so it is refused instead.
 */
class LogRefused(val kind: Kind, why: String) : Exception(why) {
    enum class Kind { MISSING, SHORTER, DIFFERENT, BAD_ANCHOR }
}

/** An event could not be saved. The log takes no more writes until it is opened again. */
class LogFault(why: String, cause: Throwable? = null) : IOException(why, cause)

/**
 * A small file beside the log that remembers which creature the log belongs
 * to and how far it had got: creature id, event count, last hash. It is what
 * lets [EventLog.open] tell "first run" from "the log went missing".
 *
 * It catches accidents (a deleted, truncated or swapped file). It is no
 * defence against someone who replaces both files.
 */
data class Anchor(val creature: String, val count: Long, val head: String) {
    private fun body() = mapOf("creature" to creature, "count" to count, "head" to head, "format" to Format.CURRENT.toLong())
    fun text(): String = Canon.encode(body() + ("check" to Canon.sha256(Format.DOMAIN_ANCHOR + "\n" + Canon.encode(body()))))

    companion object {
        fun fileFor(log: File) = File(log.path + ".anchor")

        /** Null when there is no anchor. Throws [LogRefused] for one that cannot be read: never guessed at. */
        fun read(file: File): Anchor? {
            if (!file.exists()) return null
            try {
                @Suppress("UNCHECKED_CAST")
                val o = Canon.parse(file.readText(Charsets.UTF_8).trim()) as Map<String, Any?>
                val a = Anchor(o["creature"] as String, o["count"] as Long, o["head"] as String)
                if (a.text() != Canon.encode(o)) throw IllegalArgumentException("check does not match")
                return a
            } catch (e: RuntimeException) {
                throw LogRefused(LogRefused.Kind.BAD_ANCHOR, "The creature's anchor file cannot be read (${e.message}).")
            }
        }

        /** Written whole or not at all: to a temporary file, synced, then moved over the old one. */
        fun write(file: File, a: Anchor) {
            val tmp = File(file.path + ".tmp")
            FileOutputStream(tmp).use { it.write((a.text() + "\n").toByteArray(Charsets.UTF_8)); it.fd.sync() }
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}

/**
 * Append-only, hash-chained event log: the creature's one source of truth.
 * Every table the learner keeps is a cache that replaying this file rebuilds.
 *
 * Opening verifies the whole chain (sequence, link and hash of every line)
 * and throws [LogCorrupt] if anything is off. The one thing it repairs is a
 * torn last line from a crash mid-write: that event was never acknowledged,
 * so it is cut off and [tornTail] is set.
 *
 * Opening also checks the log against its [Anchor] and throws [LogRefused]
 * if the log is missing, shorter than the anchor says, or another creature's.
 * A new log is started only when there is neither a log nor an anchor.
 *
 * Nothing is ever changed or removed: taking something back is a new event.
 *
 * A hash proves the file has not changed since it was written. It says
 * nothing about whether what was written is true.
 */
class EventLog private constructor(private val file: File?) {
    private var out: FileOutputStream? = null
    /** Events of a log that lives only in memory. */
    private val mem = ArrayList<Event>()
    var head: String = Event.GENESIS
        private set
    var nextSeq: Long = 0
        private set
    var tornTail: Boolean = false
        private set
    /** Which creature this log belongs to: set by its first event. */
    var creature: String? = null
        private set
    /** True when a log from before anchors existed was found and given one at open. */
    var adopted: Boolean = false
        private set
    /** Why the log stopped taking writes, or null while it is healthy. */
    var fault: String? = null
        private set
    /** Tests only: makes the next write fail the way a full or failing disk would. */
    internal var failWrites = false

    private fun note(e: Event) {
        if (e.seq == 0L) creature = e.str("creature") ?: "legacy-${e.hash.take(12)}"
        head = e.hash
        nextSeq = e.seq + 1
    }

    /**
     * Writes one event and returns only once it is on disk. If that cannot be
     * done it throws [LogFault] and the log refuses every later write too: a
     * half-written line may be on disk, and only opening the log again (which
     * cuts a torn line off) makes it safe to continue.
     */
    @Synchronized
    fun append(t: Long, type: String, data: Map<String, Any?> = emptyMap()): Event {
        fault?.let { throw LogFault(it) }
        val e = Event.make(nextSeq, t, type, data, head)
        if (file == null) mem += e
        else try {
            if (failWrites) throw IOException("write failed (test)")
            val stream = out ?: FileOutputStream(file, true).also { out = it }
            stream.write((e.line() + "\n").toByteArray(Charsets.UTF_8))
            stream.flush()
            stream.fd.sync()   // on disk before the learner is allowed to change
            note(e)
            Anchor.write(Anchor.fileFor(file), Anchor(creature!!, nextSeq, head))
            return e
        } catch (x: IOException) {
            val why = "could not save event ${e.seq}: ${x.message ?: x.javaClass.simpleName}"
            fault = why
            runCatching { out?.close() }; out = null
            throw LogFault(why, x)
        }
        note(e)
        return e
    }

    /** Every event so far, in order. Reads the file again: the mind is rebuilt from the log, never from a copy. */
    @Synchronized
    fun forEach(action: (Event) -> Unit) {
        if (file == null) { mem.forEach(action); return }
        if (!file.exists()) return
        var lineNo = 0
        var seen = 0L
        file.forEachLine(Charsets.UTF_8) { line ->
            lineNo++
            if (line.isEmpty() || seen >= nextSeq) return@forEachLine
            action(read(line, lineNo)); seen++
        }
    }

    @Synchronized
    fun close() { out?.close(); out = null }

    val path: String? get() = file?.absolutePath

    companion object {
        /** A log that lives only in memory, for headless runs and tests. */
        fun memory(): EventLog = EventLog(null)

        /**
         * Opens the log at [file], verifying it and handing each event to
         * [replay] in order, or starts a new one if this is truly a first run.
         */
        fun open(file: File, replay: (Event) -> Unit = {}): EventLog {
            val log = EventLog(file)
            val anchorFile = Anchor.fileFor(file)
            val anchor = Anchor.read(anchorFile)
            if (!file.exists()) {
                if (anchor != null) throw LogRefused(LogRefused.Kind.MISSING,
                    "The event log is missing, but a creature with ${anchor.count} events was living here.")
                file.parentFile?.mkdirs()
                return log
            }
            val bytes = file.readBytes()
            var keep = bytes.size
            if (bytes.isNotEmpty() && bytes.last() != '\n'.code.toByte()) {
                keep = bytes.lastIndexOf('\n'.code.toByte()) + 1
                log.tornTail = true
            }
            var lineNo = 0
            var anchoredHash: String? = null
            String(bytes, 0, keep, Charsets.UTF_8).lineSequence().forEach { line ->
                lineNo++
                if (line.isEmpty()) return@forEach
                val e = read(line, lineNo)
                check(e, log.nextSeq, log.head, lineNo)
                log.note(e)
                if (anchor != null && log.nextSeq == anchor.count) anchoredHash = e.hash
                replay(e)
            }
            if (anchor != null) {
                if (log.nextSeq < anchor.count) throw LogRefused(LogRefused.Kind.SHORTER,
                    "The event log holds ${log.nextSeq} events, but ${anchor.count} had been saved. Part of its life is missing.")
                if (anchoredHash != anchor.head || log.creature != anchor.creature) throw LogRefused(LogRefused.Kind.DIFFERENT,
                    "The event log is not the one this creature was writing.")
            }
            // Only now, with everything before it verified, cut the torn line off.
            if (log.tornTail) RandomAccessFile(file, "rw").use { it.setLength(keep.toLong()) }
            if (log.nextSeq > 0 && (anchor == null || anchor.count != log.nextSeq)) {
                // A log from before anchors existed is adopted, and says so. A log that got
                // one event ahead of its anchor (a crash between the two writes) is caught up.
                if (anchor == null) log.adopted = true
                Anchor.write(anchorFile, Anchor(log.creature!!, log.nextSeq, log.head))
            }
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
                check(e, n, head, lineNo)
                head = e.hash
                n++
            }
            return n
        }

        private fun check(e: Event, seq: Long, head: String, lineNo: Int) {
            if (e.seq != seq) throw LogCorrupt(lineNo, "sequence ${e.seq}, expected $seq")
            if (e.prev != head) throw LogCorrupt(lineNo, "does not link to the line before it")
            val expect = try { Event.digest(e.seq, e.t, e.type, e.data, e.prev, e.v) } catch (x: IllegalArgumentException) { throw LogCorrupt(lineNo, x.message ?: "unknown format") }
            if (e.hash != expect) throw LogCorrupt(lineNo, "hash does not match its contents")
        }

        @Suppress("UNCHECKED_CAST")
        private fun read(line: String, lineNo: Int): Event {
            val o = try { Canon.parse(line) as? Map<String, Any?> } catch (e: IllegalArgumentException) { throw LogCorrupt(lineNo, e.message ?: "not JSON") }
                ?: throw LogCorrupt(lineNo, "not an object")
            return try {
                Event(o["seq"] as Long, o["t"] as Long, o["type"] as String, o["data"] as Map<String, Any?>, o["prev"] as String, o["hash"] as String,
                    (o["v"] as Long? ?: 0L).toInt())
            } catch (e: RuntimeException) {
                throw LogCorrupt(lineNo, "missing or mistyped field")
            }
        }
    }
}
