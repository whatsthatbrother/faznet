package com.faznet.tv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A movie or a series the viewer started and has not finished. For a series: the episode to go on with, whose
 * [positionMs] is 0 when the one before it was finished. No address in here: it is made from the account when needed.
 */
data class WatchItem(
    val series: Boolean,
    /** The movie's or the series' id. */
    val id: String,
    val name: String,
    val image: String?,
    val category: String,
    /** File type of the movie, or of the episode. */
    val ext: String,
    val rating: String = "",
    val year: String = "",
    val plot: String = "",
    val episodeId: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
) {
    val progress get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    fun at(e: XEpisode) = copy(episodeId = e.id, season = e.season, episode = e.number, ext = e.ext, positionMs = 0, durationMs = 0)

    fun toJson(): JSONObject = JSONObject().put("series", series).put("id", id).put("name", name).putOpt("image", image)
        .put("category", category).put("ext", ext).put("rating", rating).put("year", year).put("plot", plot.take(MAX_PLOT))
        .put("episodeId", episodeId).put("season", season).put("episode", episode).put("position", positionMs).put("duration", durationMs)

    companion object {
        private const val MAX_PLOT = 600

        fun from(o: JSONObject) = WatchItem(
            o.optBoolean("series"), o.optString("id"), o.optString("name"), o.optString("image").ifEmpty { null },
            o.optString("category"), o.optString("ext"), o.optString("rating"), o.optString("year"), o.optString("plot"),
            o.optString("episodeId"), o.optInt("season"), o.optInt("episode"), o.optLong("position"), o.optLong("duration"),
        )

        fun parse(s: String?): WatchItem? = s?.let { runCatching { from(JSONObject(it)) }.getOrNull() }
    }
}

/** What was started and not finished, newest first, for each account; movies and series apart. */
object ContinueWatching {
    private const val FILE = "continue_watching"
    private const val MAX = 30
    /** Less than this is only a look at it; also a movie wound back to its beginning. */
    const val STARTED_MS = 30_000L
    /** The closing titles: finished. */
    const val ENDING_MS = 60_000L

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    /** Not the account itself: its password does not belong in another file. */
    private fun key(a: XtreamAccount, series: Boolean) =
        "${a.server}\n${a.user}".let { it.hashCode().toString(36) + "_" + it.length } + if (series) "_s" else "_v"

    fun list(c: Context, a: XtreamAccount, series: Boolean): List<WatchItem> = runCatching {
        val j = JSONArray(prefs(c).getString(key(a, series), null) ?: "[]")
        (0 until j.length()).map { WatchItem.from(j.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun remove(c: Context, a: XtreamAccount, item: WatchItem) =
        save(c, a, item.series, list(c, a, item.series).filter { it.id != item.id })

    /** [item] plays and stands at [positionMs]; [next] is the episode after it, if there is one. */
    fun played(c: Context, a: XtreamAccount, item: WatchItem, positionMs: Long, durationMs: Long, next: WatchItem?) {
        val old = list(c, a, item.series)
        val new = after(old, item, positionMs, durationMs, next)
        if (new != old) save(c, a, item.series, new)
    }

    internal fun after(list: List<WatchItem>, item: WatchItem, positionMs: Long, durationMs: Long, next: WatchItem?): List<WatchItem> {
        val others = list.filter { it.id != item.id }
        return when {
            durationMs - positionMs < ENDING_MS -> listOfNotNull(next) + others
            // A look at another episode does not lose the place in the series.
            positionMs < STARTED_MS -> if (item.series) list else others
            else -> listOf(item.copy(positionMs = positionMs, durationMs = durationMs)) + others
        }.take(MAX)
    }

    private fun save(c: Context, a: XtreamAccount, series: Boolean, items: List<WatchItem>) =
        prefs(c).edit().putString(key(a, series), JSONArray(items.map { it.toJson() }).toString()).apply()
}
