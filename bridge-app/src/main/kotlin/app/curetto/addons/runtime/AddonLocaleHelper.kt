package app.curetto.addons.runtime

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** Builds a configuration context for an explicit BCP 47 locale tag. */
object AddonLocaleHelper {
    fun localizedContext(context: Context, localeTag: String?): Context {
        val tag = localeTag?.trim().orEmpty()
        if (tag.isEmpty()) return context
        val locale = Locale.forLanguageTag(tag)
        if (locale.language.isEmpty()) return context
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        return context.createConfigurationContext(configuration)
    }
}
