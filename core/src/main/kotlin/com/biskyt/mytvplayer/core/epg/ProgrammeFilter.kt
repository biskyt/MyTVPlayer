package com.biskyt.mytvplayer.core.epg

import java.io.InputStream

/**
 * Removes each `<programme>` element whose `channel` [keep] rejects, or that is outside the window [inWindow] gives,
 * before the XML parser reads it.
 *
 * A big guide has a million programmes, and a playlist uses a small part of its channels. The XML parser reads each
 * character of an element, also of an element it skips. This scan only looks for the next `<` and for the closing
 * tag, so a guide reads several times faster.
 *
 * When this scan cannot be sure of a channel id or a time (an entity such as `&amp;`, a non-ASCII byte, a line break,
 * a very long tag), it keeps the element: the parser then decides as before. Comments and CDATA sections pass as they
 * are.
 */
internal class ProgrammeFilter(
    private val input: InputStream,
    private val keep: (String) -> Boolean,
    /** Whether a programme from a start to an end time is in the window. */
    private val inWindow: (startMs: Long, endMs: Long) -> Boolean,
    /** Told the end of each programme of a wanted channel, kept or not (see [XmltvParser.latestEndMs]). */
    private val onWantedEnd: (endMs: Long) -> Unit = {}
) : InputStream() {
    private var buf = ByteArray(BUFFER)

    /** The next byte to look at. */
    private var pos = 0

    /** The end of the bytes read into [buf]. */
    private var limit = 0
    private var eof = false

    /** Inside a programme that is removed. */
    private var dropping = false

    /** Inside a comment or CDATA section: the bytes that end it. */
    private var special: ByteArray? = null

    /** Programmes of one channel come one after the other: the last id, and if it was kept. */
    private var lastId = ByteArray(0)
    private var lastKept = true

    private val one = ByteArray(1)

    override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        val end = passEnd()
        return if (end < 0) -1 else copy(b, off, len, end)
    }

    /**
     * Skips the programmes removed, then returns where the bytes that pass as they are from [pos] end (before the next
     * programme to look at); -1 at the end.
     */
    private fun passEnd(): Int {
        while (true) {
            if ((dropping && !skipProgramme()) || (pos == limit && !fill())) return -1
            val end = special?.let(::specialEnd) ?: nextProgramme(pos).let { if (it == pos) atTag() else it }
            if (end > pos) return end
        }
    }

    /**
     * The next `<` from [from] that starts a programme, a comment or a CDATA section, or that is too near the end of the
     * bytes read to tell; [limit] if there is none. Everything before it passes as it is, in one read.
     */
    private fun nextProgramme(from: Int): Int {
        var i = from
        while (true) {
            val lt = indexOf('<'.code.toByte(), i, limit)
            if (lt < 0) return limit
            if (limit - lt <= OPEN.size || buf[lt + 1] == '!'.code.toByte() || isProgramme(lt)) return lt
            i = lt + 1
        }
    }

    private fun isProgramme(at: Int) = startsWith(OPEN, at) && at + OPEN.size < limit && isSpace(buf[at + OPEN.size])

    /**
     * With `<` at [pos]: where the bytes that pass end. [pos] itself when a programme there is removed (then skipped),
     * or when more bytes are needed.
     */
    private fun atTag(): Int {
        ensure(CDATA_OPEN.size)
        val (open, close) = when {
            startsWith(COMMENT_OPEN, pos) -> COMMENT_OPEN to COMMENT_CLOSE
            startsWith(CDATA_OPEN, pos) -> CDATA_OPEN to CDATA_CLOSE
            else -> null to null
        }
        if (open != null) {
            special = close
            return pos + open.size
        }
        val end = programmeTagEnd()
        return when {
            end == NOT_PROGRAMME -> nextProgramme(pos + 1)
            keepTag(pos, end) -> nextProgramme(end + 1) // a programme kept passes as it is, up to the next one
            else -> {
                dropping = buf[end - 1] != '/'.code.toByte()
                pos = end + 1
                pos
            }
        }
    }

    /** In a comment or CDATA section ending with [close]: where the bytes that pass end ([pos] if more are needed). */
    private fun specialEnd(close: ByteArray): Int {
        val at = indexOf(close, pos, limit)
        val safe = limit - close.size + 1
        val end = when {
            at >= 0 -> at + close.size
            safe > pos -> return safe
            !fill() -> limit // a cut-off file: the parser reports it
            else -> return pos
        }
        special = null
        return end
    }

    override fun close() = input.close()

    private fun copy(b: ByteArray, off: Int, len: Int, end: Int): Int {
        val n = minOf(len, end - pos)
        System.arraycopy(buf, pos, b, off, n)
        pos += n
        return n
    }

    /** With `<` at [pos]: the index of the `>` that closes a `<programme` start tag, or [NOT_PROGRAMME]. */
    private fun programmeTagEnd(): Int {
        if (!ensure(OPEN.size + 1) || !isProgramme(pos)) return NOT_PROGRAMME
        var i = pos + OPEN.size
        var quote: Byte = 0
        while (true) {
            if (i == limit) {
                i -= pos // fill() moves the bytes from pos to the start
                if (!fill()) return NOT_PROGRAMME // a tag longer than the buffer, or a cut-off file
            }
            val c = buf[i]
            when {
                quote != NO_QUOTE -> if (c == quote) quote = NO_QUOTE
                c == '"'.code.toByte() || c == '\''.code.toByte() -> quote = c
                c == '>'.code.toByte() -> return i
            }
            i++
        }
    }

    /** Whether to keep the programme whose start tag is [start]..[end]: its channel is wanted, and it is in the window. */
    private fun keepTag(start: Int, end: Int): Boolean {
        // A tag this scan can't read is kept: the parser then decides.
        if (!readAttributes(start, end)) return true
        val id = channelAt
        // null: no channel id, or one that can't be read here (the parser then decides).
        val wanted = if (id < 0) null else keepChannel(valueStart(id), valueEnd(id))
        return wanted != false && inWindow(wanted == true)
    }

    /** Whether the channel is wanted; null when its id can't be read here. */
    private fun keepChannel(from: Int, to: Int): Boolean? {
        val length = to - from
        if (length == lastId.size && regionEquals(lastId, from)) return lastKept
        val id = ascii(from, to) ?: return null
        lastId = buf.copyOfRange(from, to)
        lastKept = keep(id)
        return lastKept
    }

    /**
     * As [XmltvParser] finds it; true when a time can't be read here (the parser then decides). For a programme of a
     * [wanted] channel, also tells [onWantedEnd] when it ends.
     */
    private fun inWindow(wanted: Boolean): Boolean {
        val startMs = time(startAt) ?: return true
        val stop = stopAt
        val stopMs = time(stop)
        if (stop >= 0 && stopMs == null) return true
        val endMs = XmltvParser.endOf(startMs, stopMs)
        if (wanted) onWantedEnd(endMs)
        return inWindow(startMs, endMs)
    }

    private fun time(value: Long): Long? = if (value < 0) null else XmltvParser.parseTime(ascii(valueStart(value), valueEnd(value)))

    /**
     * The bytes [from]..[to] as text, or null if they aren't plain ASCII without entities and line breaks (the parser
     * reads those differently).
     */
    private fun ascii(from: Int, to: Int): String? {
        for (k in from until to) if (buf[k] < ' '.code.toByte() || buf[k] == '&'.code.toByte()) return null
        return String(buf, from, to - from, Charsets.ISO_8859_1)
    }

    /** Where the values of `channel`, `start` and `stop` are in the last tag read (see [readAttributes]); -1: none. */
    private var channelAt = -1L
    private var startAt = -1L
    private var stopAt = -1L

    /**
     * Finds where the values of `channel`, `start` and `stop` are in the tag [start]..[end] (packed as start * 2^32 +
     * end, see [valueStart]), in one pass: each programme of a big guide has its tag read, so this runs a million
     * times. The first of each counts, as for the parser. Returns false for a tag it can't read (an attribute without
     * a quoted value).
     */
    private fun readAttributes(start: Int, end: Int): Boolean {
        channelAt = -1
        startAt = -1
        stopAt = -1
        var i = skipSpaces(start + OPEN.size, end)
        // To the end of the tag, also of an empty one ("/>").
        while (i < end && !(i == end - 1 && buf[i] == '/'.code.toByte())) {
            val name = i
            while (i < end && buf[i] != '='.code.toByte() && !isSpace(buf[i])) i++
            val value = valueAfter(i, end)
            if (value < 0) return false
            when {
                isName(CHANNEL, name, i) -> if (channelAt < 0) channelAt = value
                isName(START, name, i) -> if (startAt < 0) startAt = value
                isName(STOP, name, i) -> if (stopAt < 0) stopAt = value
            }
            i = skipSpaces(valueEnd(value) + 1, end)
        }
        return true
    }

    /** After an attribute's name at [from]: where its quoted value is (packed, see [valueStart]), or -1 if there is none. */
    private fun valueAfter(from: Int, end: Int): Long {
        var i = skipSpaces(from, end)
        if (i == end || buf[i] != '='.code.toByte()) return -1
        i = skipSpaces(i + 1, end)
        val quote = if (i < end) buf[i] else 0
        val close = if (quote == '"'.code.toByte() || quote == '\''.code.toByte()) indexOf(quote, i + 1, end) else -1
        return if (close < 0) -1 else (i + 1).toLong() shl 32 or close.toLong()
    }

    private fun skipSpaces(from: Int, end: Int): Int {
        var i = from
        while (i < end && isSpace(buf[i])) i++
        return i
    }

    private fun isName(name: ByteArray, from: Int, to: Int) = to - from == name.size && regionEquals(name, from)

    private fun valueStart(packed: Long) = (packed ushr 32).toInt()
    private fun valueEnd(packed: Long) = packed.toInt()

    /** Reads past the end of a removed programme. Returns false at the end of the input. */
    private fun skipProgramme(): Boolean {
        while (true) {
            var close = indexOfClose(pos, limit)
            // Not a longer name, such as </programme-info>.
            while (close >= 0 && close + CLOSE.size < limit && !isNameEnd(buf[close + CLOSE.size])) {
                close = indexOfClose(close + 1, limit)
            }
            val gt = if (close < 0) -1 else indexOf('>'.code.toByte(), close + CLOSE.size, limit)
            if (gt >= 0) {
                pos = gt + 1
                dropping = false
                return true
            }
            // Keep what can be a closing tag cut across two reads.
            pos = if (close >= 0) close else maxOf(pos, limit - CLOSE.size + 1)
            if (!fill()) return false
        }
    }

    /** At least [n] bytes from [pos], reading more if needed. */
    private fun ensure(n: Int): Boolean {
        while (limit - pos < n) if (!fill()) return false
        return true
    }

    /** Moves the unread bytes to the start of [buf] and reads more. Returns false when no more could be read. */
    private fun fill(): Boolean {
        if (eof) return false
        if (pos > 0) {
            System.arraycopy(buf, pos, buf, 0, limit - pos)
            limit -= pos
            pos = 0
        }
        if (limit == buf.size) {
            if (buf.size >= MAX_BUFFER) return false
            buf = buf.copyOf(buf.size * 2)
        }
        val n = input.read(buf, limit, buf.size - limit)
        if (n < 0) {
            eof = true
            return false
        }
        limit += n
        return true
    }

    private fun indexOf(b: Byte, from: Int, to: Int): Int {
        for (i in from until to) if (buf[i] == b) return i
        return -1
    }

    private fun indexOf(pattern: ByteArray, from: Int, to: Int): Int {
        var i = indexOf(pattern[0], from, to)
        while (i >= 0 && i + pattern.size <= to) {
            if (startsWith(pattern, i)) return i
            i = indexOf(pattern[0], i + 1, to)
        }
        return -1
    }

    /**
     * The first [CLOSE] in [from]..[to], or -1. Most of a big guide is the programmes removed, read only to find where
     * each ends: this looks at the last byte that [CLOSE] could end at, and moves on by up to its length (Horspool's
     * search), so it reads a few bytes of each word of text, not each byte.
     */
    private fun indexOfClose(from: Int, to: Int): Int {
        val last = CLOSE.size - 1
        var i = from
        while (i + last < to) {
            val b = buf[i + last]
            if (b == CLOSE[last] && regionEquals(CLOSE, i)) return i
            i += CLOSE_SHIFT[b.toInt() and 0xff]
        }
        return -1
    }

    private fun startsWith(pattern: ByteArray, at: Int): Boolean = at + pattern.size <= limit && regionEquals(pattern, at)

    private fun regionEquals(pattern: ByteArray, at: Int): Boolean {
        for (k in pattern.indices) if (buf[at + k] != pattern[k]) return false
        return true
    }

    private fun isNameEnd(b: Byte) = b == '>'.code.toByte() || isSpace(b)

    private fun isSpace(b: Byte) = b == ' '.code.toByte() ||
        b == '\n'.code.toByte() ||
        b == '\t'.code.toByte() ||
        b == '\r'.code.toByte()

    private companion object {
        const val BUFFER = 64 * 1024
        const val MAX_BUFFER = 1024 * 1024
        const val NOT_PROGRAMME = -1
        const val NO_QUOTE: Byte = 0
        val COMMENT_OPEN = "<!--".toByteArray()
        val COMMENT_CLOSE = "-->".toByteArray()
        val CDATA_OPEN = "<![CDATA[".toByteArray()
        val CDATA_CLOSE = "]]>".toByteArray()
        val OPEN = "<programme".toByteArray()
        val CLOSE = "</programme".toByteArray()

        /** How far [indexOfClose] moves on after each byte: from the last place it has in [CLOSE] to the end. */
        val CLOSE_SHIFT = IntArray(256) { CLOSE.size }.also { shift ->
            for (k in 0 until CLOSE.size - 1) shift[CLOSE[k].toInt() and 0xff] = CLOSE.size - 1 - k
        }
        val CHANNEL = "channel".toByteArray()
        val START = "start".toByteArray()
        val STOP = "stop".toByteArray()
    }
}
