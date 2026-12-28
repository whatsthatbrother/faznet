package com.faznet.tv.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReopenWatchTest {
    private val ended = EndedWatch()
    private val filling = FillingWatch()

    @Test fun aShortClipIsGivenUpAfterFiveTimes() {
        assertEquals(listOf(1_000L, 2_000L, 3_000L, 4_000L, 5_000L), List(5) { ended.onEnded(1_000) })
        assertNull(ended.onEnded(1_000))
        assertNull(ended.onEnded(1_000))
    }

    @Test fun aChannelThatPlayedForAWhileIsAlwaysOpenedAgain() {
        repeat(20) { assertEquals(1_000L, ended.onEnded(3_600_000)) }
    }

    @Test fun playingForAWhileOrAnotherChannelStartsOver() {
        repeat(6) { ended.onEnded(0) }
        assertEquals(1_000L, ended.onEnded(EndedWatch.STEADY_MS))
        repeat(6) { ended.onEnded(0) }
        ended.reset()
        assertEquals(1_000L, ended.onEnded(0))
    }

    @Test fun aBufferThatFillsIsLeftAlone() {
        filling.start(0)
        assertTrue(filling.stillFilling(800, 100))
        assertTrue(filling.stillFilling(1_600, 100))
    }

    @Test fun aBufferThatDoesNotGrowOrANetworkThatIsQuietIsNot() {
        filling.start(5_000) // full, and still no picture: waiting does not help
        assertFalse(filling.stillFilling(5_000, 100))
        filling.start(0)
        assertFalse(filling.stillFilling(800, 4_000))
        filling.start(0)
        assertFalse(filling.stillFilling(0, 100)) // something comes, but nothing that can be played
    }

    @Test fun theLastResortWaitsForAnOpeningThatJustBegan() {
        val watch = ProgressWatch().apply { reset(0) }
        watch.check(0, 0, 0, shown = true, zapping = false)
        watch.opened(14_900)
        assertNull(watch.check(16_000, 0, 0, shown = true, zapping = false))
        assertNotNull(watch.check(20_000, 0, 0, shown = true, zapping = false))
    }
}
