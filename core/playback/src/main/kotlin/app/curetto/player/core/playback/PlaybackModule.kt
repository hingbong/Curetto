package app.curetto.player.core.playback

import app.curetto.player.core.model.PlayerGateway
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackModule {
    @Binds
    abstract fun bindPlayerGateway(implementation: PlayerGatewayImpl): PlayerGateway

    companion object {
        @Provides
        @Singleton
        fun provideSleepTimerCoordinator(): SleepTimerCoordinator = SleepTimerCoordinator()
    }
}
