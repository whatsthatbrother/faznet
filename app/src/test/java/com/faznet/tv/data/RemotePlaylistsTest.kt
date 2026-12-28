package com.faznet.tv.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Playlists from the website that were deleted on the device. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RemotePlaylistsTest {
    private val repo = Repository.get(ApplicationProvider.getApplicationContext())
    private fun remote(id: Long) = Playlist("r$id", "P$id", Playlist.TYPE_URL, "http://host.invalid/$id", remoteId = id)
    private fun ids() = repo.playlists().map { it.id }

    @Before fun clean() {
        repo.mergeRemote(emptyList())
        repo.playlists().forEach { repo.removePlaylist(it.id) }
    }

    @Test fun deletedHereItDoesNotComeBack() {
        assertTrue(repo.mergeRemote(listOf(remote(1), remote(2))))
        repo.removePlaylist("r1")
        assertFalse(repo.mergeRemote(listOf(remote(1), remote(2))))
        assertEquals(listOf("r2"), ids())
        assertEquals("r2", repo.activeId)
    }

    @Test fun addedAgainOnTheWebsiteItIsANewOne() {
        repo.mergeRemote(listOf(remote(1)))
        repo.removePlaylist("r1")
        repo.mergeRemote(listOf(remote(1), remote(3)))
        assertEquals(listOf("r3"), ids())
    }

    @Test fun removedOnTheWebsiteTooNothingIsRemembered() {
        repo.mergeRemote(listOf(remote(1)))
        repo.removePlaylist("r1")
        repo.mergeRemote(emptyList())
        repo.mergeRemote(listOf(remote(1)))
        assertEquals(listOf("r1"), ids())
    }

    @Test fun onesAddedOnTheDeviceStay() {
        repo.addPlaylist(Playlist("a", "Mine", Playlist.TYPE_URL, "http://host.invalid/m"))
        repo.mergeRemote(listOf(remote(1)))
        repo.removePlaylist("r1")
        repo.mergeRemote(listOf(remote(1)))
        assertEquals(listOf("a"), ids())
    }
}
