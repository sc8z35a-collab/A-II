package com.aii.player

import com.aii.player.ui.components.FastThumbnailEngine
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastThumbnailKeyTest {

    @Test
    fun distinctAudioUrisProduceDistinctKeys() {
        val keyA = FastThumbnailEngine.makeKey(
            uriString = "content://media/external/audio/media/101",
            isVideo = false,
            large = false
        )
        val keyB = FastThumbnailEngine.makeKey(
            uriString = "content://media/external/audio/media/102",
            isVideo = false,
            large = false
        )

        assertNotEquals("Distinct tracks must never collide in thumbnail cache", keyA, keyB)
    }

    @Test
    fun listAndHighResTiersUseDistinctKeys() {
        val uri = "content://media/external/video/media/42"
        val smallKey = FastThumbnailEngine.makeKey(uri, isVideo = true, large = false)
        val largeKey = FastThumbnailEngine.makeKey(uri, isVideo = true, large = true)

        assertNotEquals(smallKey, largeKey)
    }

    @Test
    fun pairedFallbackUriIsReflectedInCacheKey() {
        val audioUri = "content://media/external/audio/media/55"
        val videoUri = "content://media/external/video/media/77"
        val plainKey = FastThumbnailEngine.makeKey(audioUri, isVideo = false, large = false)
        val pairedKey = FastThumbnailEngine.makeKey(
            uriString = audioUri,
            isVideo = false,
            large = false,
            fallbackUriString = videoUri
        )

        assertNotEquals(plainKey, pairedKey)
        assertTrue(pairedKey.contains(videoUri))
    }
}
