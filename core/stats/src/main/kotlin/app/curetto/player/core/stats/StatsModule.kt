package app.curetto.player.core.stats

import app.curetto.player.core.model.StatsRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class StatsModule {
    @Binds
    abstract fun bindStatsRepository(implementation: StatsRepositoryImpl): StatsRepository
}
