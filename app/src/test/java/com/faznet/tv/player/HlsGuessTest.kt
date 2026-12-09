package com.faznet.tv.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsGuessTest {
    private val guess = HlsGuess()

    @Test fun triesHlsOnlyOnce() {
        assertTrue(guess.tryHls())
        assertTrue(guess.forced)
        assertFalse(guess.tryHls())
    }

    @Test fun badAnswerGoesBackAndDoesNotAlternate() {
        guess.tryHls()
        guess.failed()
        assertFalse(guess.forced)
        assertFalse(guess.tryHls())
    }

    @Test fun rememberedOnlyOnceItPlays() {
        guess.tryHls()
        assertTrue(guess.ready())
        guess.failed()
        assertTrue(guess.forced)
    }

    @Test fun playingAsBeforeAllowsAnotherGuessLater() {
        guess.tryHls()
        guess.failed()
        assertFalse(guess.ready())
        assertTrue(guess.tryHls())
    }

    @Test fun anotherChannelStartsClean() {
        guess.tryHls()
        guess.ready()
        guess.reset()
        assertFalse(guess.forced)
        assertTrue(guess.tryHls())
    }
}
