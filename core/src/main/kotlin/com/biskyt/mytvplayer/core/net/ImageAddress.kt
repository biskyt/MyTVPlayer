package com.biskyt.mytvplayer.core.net

/**
 * Picture addresses with a key that changes. Some providers add a key (`k=` and a long value) to each logo and poster
 * address, and send a new key with each download of the lists (the owner's provider, 2026-12-06). A key that is two
 * days old still works, and an address with no key does not.
 *
 * The key is the only part that tells the pictures apart: each address of that provider is the same without it. The
 * key is coded again at each download, so a new key can be the same picture or another one. A refresh keeps a row's
 * stored address when only the key changed (see XtreamLists.images), so that it does not write each row again. The
 * image cache must use the whole address: without the key, every picture is the same one (1.55.1, fixed in 1.55.3).
 * If pictures stop loading, check first that the stored keys did not expire (see XtreamLists.RENEW_IMAGES_MS).
 */
object ImageAddress {
    /** [url] without its key, to compare two addresses. An address with no key stays the same. */
    internal fun withoutKey(url: String): String {
        val query = url.indexOf('?')
        if (query < 0) return url
        val end = url.indexOf('#', query).takeIf { it >= 0 } ?: url.length
        val params = url.substring(query + 1, end).split('&')
        val kept = params.filterNot { it.startsWith(KEY) && it.length - KEY.length >= MIN_KEY_LENGTH }
        if (kept.size == params.size) return url
        val rest = if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        return url.substring(0, query) + rest + url.substring(end)
    }

    /** Whether [a] and [b] are the same address, or the same address with another key (not always the same picture). */
    fun sameWithoutKey(a: String?, b: String?): Boolean = a == b || (a != null && b != null && withoutKey(a) == withoutKey(b))

    private const val KEY = "k="

    /** A shorter `k` value can name the picture itself, so it stays in the address. The provider's keys have 88. */
    private const val MIN_KEY_LENGTH = 32
}
