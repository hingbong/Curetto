package app.curetto.player.core.designsystem.image

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.memoryCacheMaxSizePercentWhileInBackground
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Builds the Curetto Coil loader. The loader has no disk cache: artwork lives in the audio file
 * and is memory-cached per album and size only.
 *
 * Crossfade stays off globally. Compose recreates an AsyncImage request when a cover scrolls back
 * into view, and fading in a memory-cache hit makes lists and detail pages flash their placeholder.
 */
object CurettoImageLoader {
    @JvmStatic
    fun create(context: Context): ImageLoader {
        val appContext = context.applicationContext
        return ImageLoader.Builder(appContext)
            .components {
                add(AlbumArtKeyer())
                add(AudioArtworkFetcher.Factory(appContext))
            }
            // Release artwork memory when the app goes to the background (Android 17 memory cap).
            .memoryCacheMaxSizePercentWhileInBackground(0.2)
            .build()
    }

    /**
     * Installs the Curetto loader as Coil's singleton. MUST be called once from
     * `Application.onCreate` before any Coil API is used (calling it after the singleton was
     * already created throws). Repeated calls are safe.
     */
    @JvmStatic
    fun install(context: Context) {
        val appContext = context.applicationContext
        SingletonImageLoader.setSafe { CurettoImageLoader.create(appContext) }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object CurettoImageLoaderModule {
    /**
     * Exposes the same singleton loader that Compose uses, so notifications and other Hilt
     * consumers reuse its memory cache.
     */
    @Provides
    @Singleton
    fun provideImageLoader(@ApplicationContext context: Context): ImageLoader {
        CurettoImageLoader.install(context)
        return SingletonImageLoader.get(context)
    }
}
