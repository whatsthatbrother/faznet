package com.faznet.tv.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ContinueWatchingTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val account = XtreamAccount("http://host.invalid", "user", "secretpass")
    private val hour = 3_600_000L

    private fun movie(id: String) = WatchItem(false, id, "Film $id", null, "10", "mkv")
    private fun episode(n: Int) = WatchItem(true, "7", "Show", "http://i/x.jpg", "20", "mp4").at(XEpisode("e$n", 1, n, "", "mp4", ""))
    private fun play(i: WatchItem, at: Long, next: WatchItem? = null) = ContinueWatching.played(c, account, i, at, hour, next)
    private fun list(series: Boolean) = ContinueWatching.list(c, account, series)

    @Test fun aStartedMovieIsKeptNewestFirstAndOnlyOnce() {
        play(movie("1"), 10 * 60_000L)
        play(movie("2"), 5 * 60_000L)
        play(movie("1"), 30 * 60_000L)
        assertEquals(listOf("1", "2"), list(false).map { it.id })
        assertEquals(0.5f, list(false).first().progress, 0.001f)
        assertEquals(emptyList<WatchItem>(), list(true))
    }

    @Test fun aLookAtItOrTheClosingTitlesAreNotKept() {
        play(movie("1"), 10_000)
        assertEquals(0, list(false).size)
        play(movie("1"), 10 * 60_000L)
        play(movie("1"), hour - 30_000)
        assertEquals(0, list(false).size)
    }

    @Test fun aFinishedEpisodeMakesRoomForTheNextOne() {
        play(episode(1), 20 * 60_000L, episode(2))
        assertEquals(1, list(true).single().episode)
        play(episode(1), hour, episode(2))
        assertEquals(episode(2), list(true).single())
        play(episode(2), 5_000, null) // only just begun: still the one to go on with
        assertEquals(2, list(true).single().episode)
        play(episode(2), hour, null)
        assertEquals(0, list(true).size)
    }

    @Test fun everyAccountHasItsOwnAndThePasswordIsNotWrittenDown() {
        play(movie("1"), 10 * 60_000L)
        assertEquals(0, ContinueWatching.list(c, account.copy(user = "other"), false).size)
        val saved = c.getSharedPreferences("continue_watching", Context.MODE_PRIVATE).all.toString()
        assertFalse(saved.contains("secretpass"))
        ContinueWatching.remove(c, account, movie("1"))
        assertEquals(0, list(false).size)
    }

    @Test fun theListStaysShortAndSurvivesTheIntent() {
        repeat(40) { play(movie("$it"), 10 * 60_000L) }
        assertEquals(30, list(false).size)
        assertEquals("39", list(false).first().id)
        assertEquals(episode(3), WatchItem.parse(episode(3).toJson().toString()))
        assertEquals(null, WatchItem.parse("broken"))
    }
}
