package app.curetto.addons.runtime

import android.content.Context
import app.curetto.addon.api.AddonActionResponse
import app.curetto.addon.api.AddonDescriptor
import app.curetto.addon.api.AddonStatus

/** One headless add-on hosted by this package. */
interface AddonHandler {
    val addonId: String

    fun describe(context: Context, localeTag: String?): AddonDescriptor

    fun status(context: Context, localeTag: String?): AddonStatus

    fun performAction(
        context: Context,
        actionId: String,
        input: String?,
        localeTag: String?
    ): AddonActionResponse

    fun stop(context: Context)
}
