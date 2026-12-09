package com.biskyt.mytvplayer.core.epg

import java.util.Locale

/**
 * A channel's name without what its category says already (the owner, 2026-12-09): "USA: ALTITUDE SPORTS 2" in
 * "USA: SPORTS NETWORK" is "ALTITUDE SPORTS 2", "PRIME: ABC7 NEW YORK" in "USA: PRIME" is "ABC7 NEW YORK", and
 * ":Fubo US 17" is "Fubo US 17". The provider's name is kept for the guide matching, which reads its country prefix.
 *
 * It runs for each channel when a list is read, also on a slow TV: [Names] reads each category's name once, when its
 * first channel with a prefix needs it, and a name with no ":" or "|" near its start needs no regex.
 */
object ShortChannelNames {
    /** A prefix before ":" or "|": up to 20 characters, without brackets ("CA (SN+ 001): …" keeps its own). */
    private val prefix = Regex("""^([^:|\[\]()]{1,20}?)\s*[:|]\s*""")

    /** A tag in square brackets at the start ("[24/7 O-D] ALIAS"). */
    private val leadingTag = Regex("""^\[([^\]]{1,20})]\s*""")

    /** Square-bracket tags, which say nothing about which channel it is ("[1080p]", "[H265]"). */
    private val tags = Regex("""\[[^\]]*]""")
    private val words = Regex("""[\p{L}\p{N}&+]+""")
    private val nameChar = Regex("""[\p{L}\p{N}]""")

    /**
     * The version of these rules. Bump it when they change: the channel lists are then read once more, to save the new
     * short names (it is in their key; see XtreamLists). 1: the first (1.57.0).
     */
    const val RULES = 1

    /** Where a prefix's ":" or "|" can be: after a prefix of up to 20 characters and its spaces. */
    private const val PREFIX_END = 24
    private val separators = charArrayOf(':', '|')

    /** Short names for the channels of one list. [categoryName] gives the name of a category from its id. */
    class Names(private val categoryName: (String) -> String?) {
        private val categories = HashMap<String, Category?>()

        /** [name] without what its category says already, or null when nothing is taken out. */
        fun of(name: String, categoryId: String): String? {
            val trimmed = name.trim()
            // Most names have no prefix: no regex for them, and no category read.
            if (!trimmed.startsWith('[') && trimmed.indexOfAny(separators) !in 0 until PREFIX_END) return null
            val category = if (categoryId in categories) {
                categories[categoryId]
            } else {
                categoryName(categoryId)?.let(::Category).also { categories[categoryId] = it }
            }
            // A category not known: only the colons and bars at the start are taken out.
            return if (category != null) short(trimmed, category) else named(withoutSeparators(trimmed).trim(), trimmed)
        }
    }

    /** What a category's name says, read once for all of its channels. */
    private class Category(name: String) {
        val upper = ChannelNames.stripAccents(name).uppercase(Locale.ROOT)
        val code: String?
        val country: String?

        /**
         * Its words without tags, in order, for short forms: "PSF08" in "UK: PSF [1080p]" keeps its number. Tags say
         * nothing of the channels' names: a prefix that is only words in them ("BBC:" in "UK: REGIONAL [BBC ITV]") stays.
         */
        val nameWords: List<String>

        /** The same words, to look up. */
        val words: Set<String>

        init {
            val found = prefix.find(upper)
            code = found?.groupValues?.get(1)?.trim()
            country = code?.let(ChannelNames::providerCountry)
            val rest = if (found != null) upper.substring(found.range.last + 1) else upper
            nameWords = listOfNotNull(code) + wordsOf(tags.replace(rest, " "))
            words = nameWords.toHashSet()
        }

        /** Whether each prefix found says what the category does, kept as many channels have the same prefix. */
        val says = HashMap<String, Boolean>()
    }

    private fun wordsOf(text: String) = words.findAll(text).map { it.value }

    /** [trimmed] without what [category] says already, or null when nothing is taken out. */
    private fun short(trimmed: String, category: Category): String? {
        var s = trimmed
        // A name can repeat the category twice ("USA: PRIME: …"); a second pass covers it.
        var passes = 0
        while (passes++ < 2) {
            val before = s
            s = withoutSeparators(s)
            val p = prefix.find(s)
            if (p != null) {
                val code = p.groupValues[1].trim()
                if (category.says.getOrPut(code) { says(code, category) }) s = s.substring(p.range.last + 1)
            }
            if (s.startsWith('[')) {
                val t = leadingTag.find(s)
                if (t != null && "[${ChannelNames.stripAccents(t.groupValues[1]).uppercase(Locale.ROOT)}]" in category.upper) {
                    s = s.substring(t.range.last + 1)
                }
            }
            if (s == before) break
        }
        return named(withoutSeparators(s).trim(), trimmed)
    }

    /** [s], when it differs from the provider's [name] and has more than tags: else null, to show [name] as it is. */
    private fun named(s: String, name: String): String? {
        if (s == name) return null
        val named = if ('[' in s) nameChar.containsMatchIn(tags.replace(s, "")) else s.any { it.isLetterOrDigit() }
        return s.takeIf { named }
    }

    /** [s] without colons, bars and spaces at the start, which a provider leaves when its text before them is empty. */
    private fun withoutSeparators(s: String) = s.trimStart { it.isWhitespace() || it == ':' || it == '|' }

    /**
     * Whether a name's [prefix] says what the category does: its country or code, only words of its name, or a short
     * form of them ("T2" in "NL: TELE2", "ES-C" in "ESP: CABEL TV", "UK-NOWTV" in "UK: NOW TV").
     */
    private fun says(prefix: String, category: Category): Boolean {
        val p = ChannelNames.stripAccents(prefix).uppercase(Locale.ROOT)
        val catCountry = category.country
        if (p == category.code || (catCountry != null && ChannelNames.providerCountry(p) == catCountry)) return true
        val own = wordsOf(p).toList()
        if (own.isEmpty()) return false
        return own.all { it in category.words || (catCountry != null && ChannelNames.providerCountry(it) == catCountry) } ||
            (!place(p) && shortens(own, category.nameWords))
    }

    /**
     * Whether [own] is a short form of [catWords]: each of its words starts where a category word starts, and its
     * letters come in the same order in the category's words. It needs 2 characters at least, and each word starts
     * with a letter: "AHL 10" in "CAN: AHL [1080p]" keeps its number.
     */
    private fun shortens(own: List<String>, catWords: List<String>): Boolean {
        if (own.sumOf { it.length } < 2 || own.any { !it[0].isLetter() }) return false
        val text = catWords.joinToString("")
        val starts = catWords.runningFold(0) { at, word -> at + word.length }.dropLast(1)
        var from = 0
        for (word in own) {
            from = starts.firstNotNullOfOrNull { start ->
                if (start >= from && text[start] == word[0]) endOf(word, text, start) else null
            } ?: return false
        }
        return true
    }

    /**
     * Whether [code] names a country, a US state or a language ("CA", "LA", "UT", "EN"): it then says something of its own,
     * also when its letters are in the category ("LA" in "USA: LOCALS").
     */
    private fun place(code: String) =
        ChannelNames.providerCountry(code) != null || ChannelNames.isStateCode(code) || CategoryLanguageDetector.isLanguageCode(code)

    /** Where [word] ends when its letters are found in order in [text] from [start], or null. */
    private fun endOf(word: String, text: String, start: Int): Int? {
        var at = start
        for (c in word) {
            at = text.indexOf(c, at)
            if (at < 0) return null
            at++
        }
        return at
    }
}
