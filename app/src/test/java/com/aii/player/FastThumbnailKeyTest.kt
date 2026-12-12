package com.aii.player

import com.aii.player.ui.components.FastThumbnailEngine
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastThumbnailKeyTest {

    @Test
    fun distinctAudioUrisSharingDownloadAlbumIdProduceDistinctKeys() {
        val sharedDownloadAlbumId = 987654L
        val keyA = FastThumbnailEngine.makeKey(
            uriString = "content://media/external/audio/media/101",
            albumId = sharedDownloadAlbumId,
            isVideo = false,
            large = false
        )
        val keyB = FastThumbnailEngine.makeKey(
            uriString = "content://media/external/audio/media/102",
            albumId = sharedDownloadAlbumId,
            isVideo = false,
            large = false
        )

        assertNotEquals("Tracks sharing folder albumId must never collide", keyA, keyB)
    }

    @Test
    fun listAndHighResTiersUseDistinctKeys() {
        val uri = "content://media/external/video/media/42"
        val smallKey = FastThumbnailEngine.makeKey(uri, null, isVideo = true, large = false)
        val largeKey = FastThumbnailEngine.makeKey(uri, null, isVideo = true, large = true)

        assertNotEquals(smallKey, largeKey)
    }

    @Test
    fun pairedFallbackUriIsReflectedInCacheKey() {
        val audioUri = "content://media/external/audio/media/55"
        val videoUri = "content://media/external/video/media/77"
        val plainKey = FastThumbnailEngine.makeKey(audioUri, 12L, isVideo = false, large = false)
        val pairedKey = FastThumbnailEngine.makeKey(
            uriString = audioUri,
            albumId = 12L,
            isVideo = false,
            large = false,
            fallbackUriString = videoUri
        )

        assertNotEquals(plainKey, pairedKey)
        assertTrue(pairedKey.contains(videoUri))
    }
}
