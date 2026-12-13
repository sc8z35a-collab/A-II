package com.aii.player

import android.app.Application
import com.aii.player.data.repository.LibraryRepository
import com.aii.player.playback.PlaybackCoordinator

class AiiApplication : Application() {

    lateinit var libraryRepository: LibraryRepository
        private set

    lateinit var playbackCoordinator: PlaybackCoordinator
        private set

    override fun onCreate() {
        super.onCreate()
        libraryRepository = LibraryRepository(this)
        playbackCoordinator = PlaybackCoordinator(this)
    }

    // Simulated Android processes call this between tests.
    override fun onTerminate() {
        libraryRepository.close()
        super.onTerminate()
    }
}
