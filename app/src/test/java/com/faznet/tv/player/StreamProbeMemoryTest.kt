package com.faznet.tv.player

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What an Xtream address really was is kept for the next opening. No network: these addresses are never probed. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class StreamProbeMemoryTest {
    private val url = "http://host.invalid/live/u/p/1"

    @Before fun setUp() { StreamProbe.app = ApplicationProvider.getApplicationContext() }
    @After fun tearDown() { StreamProbe.forget(url); StreamProbe.app = null }

    private fun detect(u: String) = runBlocking { StreamProbe.detect(u, "ua", null) }

    @Test fun rememberedHlsWinsOverTheLookOfTheAddress() {
        assertEquals(StreamType.PROGRESSIVE, detect(url))
        StreamProbe.remember(url, StreamType.HLS)
        assertEquals(StreamType.HLS, detect(url))
    }

    @Test fun forgottenWhenItIsNotTrueAnyMore() {
        StreamProbe.remember(url, StreamType.HLS)
        StreamProbe.forget(url)
        assertEquals(StreamType.PROGRESSIVE, detect(url))
    }

    @Test fun anAddressThatSaysHlsNeedsNoMemory() {
        StreamProbe.remember(url + ".m3u8", StreamType.PROGRESSIVE)
        assertEquals(StreamType.HLS, detect(url + ".m3u8"))
        StreamProbe.forget(url + ".m3u8")
    }
}
