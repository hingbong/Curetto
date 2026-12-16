package app.curetto.player.core.designsystem.text

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat

/** A user-visible string resolvable from both Compose and non-Compose (ViewModel) code. */
sealed interface UiText {
    data class StringResource(
        @get:StringRes val resId: Int,
        val args: List<Any> = emptyList()
    ) : UiText {
        constructor(@StringRes resId: Int, vararg args: Any) : this(resId, args.toList())
    }

    data class DynamicString(val value: String) : UiText
}

/** Resolves this text against the current composition's resources. */
@Composable
fun UiText.asString(): String = when (this) {
    is UiText.DynamicString -> value
    is UiText.StringResource -> {
        val resolvedArgs = ArrayList<Any>(args.size)
        for (arg in args) {
            resolvedArgs.add(if (arg is UiText) arg.asString() else arg)
        }
        stringResource(resId, *resolvedArgs.toTypedArray())
    }
}

/**
 * Resolves this text against a language-aware context so non-Activity contexts (services,
 * ViewModels, notifications) honor the per-app language on API 29–37.
 */
fun UiText.resolve(context: Context): String = when (this) {
    is UiText.DynamicString -> value
    is UiText.StringResource -> {
        val localizedContext = ContextCompat.getContextForLanguage(context)
        val resolvedArgs = args.map { arg ->
            if (arg is UiText) arg.resolve(context) else arg
        }
        localizedContext.getString(resId, *resolvedArgs.toTypedArray())
    }
}
