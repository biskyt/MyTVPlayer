package com.biskyt.mytvplayer.ui.vod

import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString
import com.biskyt.mytvplayer.core.tmdb.TmdbCredits
import com.biskyt.mytvplayer.core.tmdb.TmdbEpisode
import com.biskyt.mytvplayer.core.tmdb.TmdbTitle
import com.biskyt.mytvplayer.core.vod.CastMember
import com.biskyt.mytvplayer.ui.common.ItemAction

// What a film's or show's More… offers (MyPlexPlayer's PlexDetailsParts.kt): its trailer, and from TMDB its people, a
// show's About and links.

/**
 * An option that needs TMDB's data (the owner, 2026-12-08): it is always shown, so that the menu does not change when
 * TMDB answers. It does [run] when it has one. Without a TMDB key, [noKey] asks for one (see [tmdbKeyPrompt]); with a
 * key [noKey] is null, and the option is greyed out until TMDB answers, or when TMDB has nothing for it.
 */
fun tmdbOption(label: String, help: String?, noKey: (() -> Unit)?, run: (() -> Unit)?): ItemAction.Run = when {
    run != null -> ItemAction.Run(label, help, run = run)
    noKey != null -> ItemAction.Run(label, help, run = noKey)
    else -> ItemAction.Run(label, help, enabled = false) {}
}

/**
 * What a film's or show's More… shares, always the same options, so that the menu does not change when TMDB answers
 * (the owner, 2026-12-08): Play trailer ([trailer] plays it), Other trailers ([otherTrailers] opens them, when TMDB has
 * more than one), Cast and crew ([showCast]), More like this ([showSimilar] opens it with the title's TMDB id), a show's
 * About ([showAbout]; a film has none, the owner, 2026-11-24) and its links in one row. [trailers] false leaves out the
 * two trailer options (the player). Each is a [tmdbOption] of [tmdb], with [noKey]. A film's items have a help line
 * under them, as its board draws them.
 */
@Suppress("LongParameterList") // one action for each option
fun titleActions(
    tmdb: TmdbTitle?,
    noKey: (() -> Unit)?,
    film: Boolean,
    trailer: (() -> Unit)?,
    otherTrailers: (() -> Unit)?,
    showCast: () -> Unit,
    showSimilar: (Int) -> Unit,
    showAbout: (() -> Unit)? = null,
    trailers: Boolean = true
): List<ItemAction> {
    fun option(label: Int, help: Int?, run: (() -> Unit)?) =
        tmdbOption(appString(label), help?.takeIf { film }?.let { appString(it) }, noKey, run)
    val crew = tmdb != null && (tmdb.cast.isNotEmpty() || tmdb.directors.isNotEmpty() || tmdb.writers.isNotEmpty())
    val links = tmdb?.links.orEmpty()
    return listOfNotNull(
        if (trailers) option(R.string.vod_play_trailer, R.string.vod_play_trailer_help, trailer) else null,
        if (trailers) {
            option(R.string.vod_other_trailers, R.string.vod_other_trailers_help, otherTrailers?.takeIf { (tmdb?.trailers?.size ?: 0) > 1 })
        } else {
            null
        },
        option(R.string.vod_cast_crew, R.string.vod_cast_crew_help, showCast.takeIf { crew }),
        option(R.string.vod_similar, R.string.vod_similar_help, tmdb?.let { t -> { showSimilar(t.id) } }),
        showAbout?.let { option(R.string.vod_about_this_show, null, it.takeIf { tmdb != null }) },
        if (links.isNotEmpty()) ItemAction.Links(appString(R.string.vod_links), links) else option(R.string.vod_links, null, null),
    )
}

/** The cast, then who directed and wrote it: everyone Cast and crew lists. */
fun castAndCrew(t: TmdbTitle?): List<CastMember> = t?.let {
    it.cast + it.directors.map { d -> d.copy(role = appString(R.string.vod_role_director)) } +
        it.writers.map { w -> w.copy(role = appString(R.string.vod_role_writer)) }
}.orEmpty()

/** An episode's own cast and crew: the show's cast in it, its guest stars, then who directed and wrote it. */
fun castAndCrew(c: TmdbCredits): List<CastMember> = c.cast + c.guestStars +
    c.directors.map { d -> d.copy(role = appString(R.string.vod_role_director)) } +
    c.writers.map { w -> w.copy(role = appString(R.string.vod_role_writer)) }

/** How many of [castAndCrew]'s first act in it: their role is their part. */
fun TmdbCredits.acting() = cast.size + guestStars.size

/** "Directed by Ana Ruiz · Written by Ana Ruiz, Paul Okafor", for an episode, where TMDB knows. */
fun episodePeople(e: TmdbEpisode): String? = people(TitleInfo(directors = e.directors.map { it.name }, writers = e.writers.map { it.name }))

/**
 * "Cast and crew" for an episode's own people ([open] opens them), as a [tmdbOption]: greyed out while [credits] are
 * unknown, or when TMDB has none.
 */
fun episodeCastAction(credits: TmdbCredits?, noKey: (() -> Unit)?, open: () -> Unit): ItemAction =
    tmdbOption(appString(R.string.vod_cast_crew), null, noKey, open.takeIf { credits?.isEmpty == false })

/**
 * An episode's options, then its show's, under "This episode" and "The show" (the series page and the player share
 * them, the owner, 2026-11-24). When one of the two has none, the other's alone, with no headings. Both always have
 * TMDB's options (see [tmdbOption]), so the headings show from the start (the owner, 2026-12-08).
 */
fun episodeAndShowActions(episode: List<ItemAction>, show: List<ItemAction>): List<ItemAction> = if (show.isEmpty() || episode.isEmpty()) {
    episode + show
} else {
    listOf(ItemAction.Heading(appString(R.string.vod_this_episode))) + episode +
        ItemAction.Heading(appString(R.string.vod_the_show)) + show
}
