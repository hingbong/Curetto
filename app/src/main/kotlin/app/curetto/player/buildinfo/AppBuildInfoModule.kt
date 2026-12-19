package app.curetto.player.buildinfo

import app.curetto.player.BuildConfig
import app.curetto.player.core.model.AppBuildInfo
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppBuildInfoModule {
    @Provides
    @Singleton
    fun provideAppBuildInfo(): AppBuildInfo = AppBuildInfo(
        appVersion = BuildConfig.VERSION_NAME,
        gitShortHash = BuildConfig.GIT_SHORT_HASH,
        commitTime = BuildConfig.GIT_COMMIT_TIME,
        buildTime = BuildConfig.BUILD_TIME
    )
}
