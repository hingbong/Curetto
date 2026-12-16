package app.curetto.player

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.curetto.player.core.designsystem.image.CurettoImageLoader
import app.curetto.player.core.scanner.ScanBootstrap
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class CurettoApplication :
    Application(),
    Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var scanBootstrap: ScanBootstrap

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        // Coil must be configured before the first image request is issued.
        CurettoImageLoader.install(this)
        scanBootstrap.start()
    }
}
