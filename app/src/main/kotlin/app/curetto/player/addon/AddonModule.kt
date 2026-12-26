package app.curetto.player.addon

import app.curetto.player.core.model.AddonGateway
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class AddonModule {
    @Binds
    @Singleton
    abstract fun bindAddonGateway(impl: AddonGatewayImpl): AddonGateway
}
