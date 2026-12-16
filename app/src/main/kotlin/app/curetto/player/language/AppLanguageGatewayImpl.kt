package app.curetto.player.language

import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import app.curetto.player.core.model.AppLanguage
import app.curetto.player.core.model.AppLanguageGateway
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

class AppLanguageGatewayImpl : AppLanguageGateway {
    override fun currentLanguage(): AppLanguage {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return AppLanguage.SYSTEM
        val language = locales[0]?.language.orEmpty()
        return if (language.startsWith("zh")) {
            AppLanguage.SIMPLIFIED_CHINESE
        } else {
            AppLanguage.ENGLISH
        }
    }

    override fun setLanguage(language: AppLanguage) {
        val locales = language.languageTag?.let { LocaleListCompat.forLanguageTags(it) }
            ?: LocaleListCompat.getEmptyLocaleList()
        AppCompatDelegate.setApplicationLocales(locales)
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AppLanguageModule {
    @Provides
    @Singleton
    fun provideAppLanguageGateway(): AppLanguageGateway = AppLanguageGatewayImpl()
}
