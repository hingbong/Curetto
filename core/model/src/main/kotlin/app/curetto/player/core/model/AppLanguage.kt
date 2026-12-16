package app.curetto.player.core.model

enum class AppLanguage(val languageTag: String?) {
    SYSTEM(null),
    ENGLISH("en"),
    SIMPLIFIED_CHINESE("zh-CN")
}

interface AppLanguageGateway {
    fun currentLanguage(): AppLanguage

    fun setLanguage(language: AppLanguage)
}
