package app.curetto.player.playback

import app.curetto.player.core.playback.SessionActivityIntentFactory
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackIntentModule {
    @Binds
    abstract fun bindSessionActivityIntentFactory(
        factory: AppSessionActivityIntentFactory
    ): SessionActivityIntentFactory
}
