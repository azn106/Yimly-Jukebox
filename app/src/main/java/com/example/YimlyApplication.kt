package com.example

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.data.api.NetworkModule
import com.example.data.datastore.PreferencesManager
import com.example.data.db.YimlyDatabase
import com.example.data.repository.AuthRepository
import com.example.data.repository.MusicRepository
import com.example.playback.PlaybackManager
import com.example.notifications.DownloadNotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class YimlyApplication : Application(), ImageLoaderFactory {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(networkModule.okHttpClient)
            .crossfade(true)
            .build()
    }

    val preferencesManager by lazy {
        PreferencesManager(this)
    }

    val database by lazy {
        YimlyDatabase.getDatabase(this)
    }

    val networkModule: NetworkModule by lazy {
        // Resolve the active token per request. This preserves OG Yimly Music's
        // in-memory authentication when Remember Me is disabled.
        NetworkModule(
            preferencesManager = preferencesManager,
            tokenProvider = { authRepository.getActiveTokenSync() },
            scope = applicationScope
        )
    }

    val musicRepository by lazy {
        MusicRepository(
            musicDao = database.musicDao(),
            apiService = networkModule.apiService,
            coroutineScope = applicationScope,
            context = this,
            preferencesManager = preferencesManager,
            activeTokenProvider = { authRepository.getActiveTokenSync() }
        )
    }

    val authRepository: AuthRepository by lazy {
        AuthRepository(
            apiService = networkModule.apiService,
            preferencesManager = preferencesManager
        )
    }



    val playbackManager by lazy {
        PlaybackManager(
            context = this,
            musicRepository = musicRepository,
            preferencesManager = preferencesManager,
            snapshotRepository = com.example.playback.PlaybackSnapshotRepository(preferencesManager),
            coroutineScope = applicationScope,
            sharedNetworkModule = networkModule
        )
    }

    val playbackClient by lazy {
        com.example.playback.PlaybackClient(
            context = this,
            coroutineScope = applicationScope
        )
    }

    val downloadNotificationManager by lazy {
        DownloadNotificationManager(this)
    }

    override fun onCreate() {
        super.onCreate()
    }
}
