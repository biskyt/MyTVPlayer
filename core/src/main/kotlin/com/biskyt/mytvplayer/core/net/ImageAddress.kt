package com.biskyt.mytvplayer.core.net

/**
 * Picture addresses with a key that changes. Some providers add a key (`k=` and a long value) to each logo and poster
 * address, and send a new key with each download of the lists, while the picture stays the same (the owner's provider,
 * 2026-12-06). A key that is two days old still works, and an address with no key does not.
 *
 * The app compares and caches these addresses without the key, so that a new key does not make it write each row
 * again or download each picture again. If pictures stop loading, check first that the stored keys did not expire
 * (see XtreamLists.RENEW_IMAGES_MS).
 */
object ImageAddress {
    /** [url] without its key, for the image cache and to compare two addresses. An address with no key stays the same. */
    fun withoutKey(url: String): String {
        val query = url.indexOf('?')
        if (query < 0) return url
        val end = url.indexOf('#', query).takeIf { it >= 0 } ?: url.length
        val params = url.substring(query + 1, end).split('&')
        val kept = params.filterNot { it.startsWith(KEY) && it.length - KEY.length >= MIN_KEY_LENGTH }
        if (kept.size == params.size) return url
        val rest = if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        return url.substring(0, query) + rest + url.substring(end)
    }

    /** Whether [a] and [b] are the same picture: the same address, or the same address with another key. */
    fun sameImage(a: String?, b: String?): Boolean = a == b || (a != null && b != null && withoutKey(a) == withoutKey(b))

    private const val KEY = "k="

    /** A shorter `k` value can name the picture itself, so it stays in the address. The provider's keys have 88. */
    private const val MIN_KEY_LENGTH = 32
}
