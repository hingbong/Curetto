package app.curetto.addons.runtime

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import app.curetto.addon.api.AddonCodec
import app.curetto.addon.api.AddonContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * Signature-protected ContentProvider exposing every add-on hosted by this package to the
 * Curetto host through the multi-addon provider protocol.
 */
class AddonsControlProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val callerUid = Binder.getCallingUid()
        val appContext = context?.applicationContext ?: return null
        if (callerUid != Process.myUid() &&
            appContext.packageManager.checkSignatures(callerUid, Process.myUid()) !=
            PackageManager.SIGNATURE_MATCH
        ) {
            throw SecurityException(
                "Caller UID $callerUid is not signed with the Curetto certificate"
            )
        }
        val preferences = AddonHostPreferences(appContext)
        val requestedLocale = extras?.getString(AddonContract.EXTRA_LOCALE_TAG)
            ?.takeIf { it.isNotBlank() }
        if (requestedLocale != null) {
            runBlocking(Dispatchers.IO) {
                if (preferences.currentHostLocaleTag() != requestedLocale) {
                    preferences.setHostLocaleTag(requestedLocale)
                }
            }
        }
        val effectiveLocaleTag = requestedLocale ?: runBlocking(Dispatchers.IO) {
            preferences.currentHostLocaleTag()
        }
        return when (method) {
            AddonContract.METHOD_LIST_ADDONS -> {
                val descriptors = AddonRegistry.handlers.map { handler ->
                    handler.describe(appContext, effectiveLocaleTag)
                }
                jsonBundle(AddonCodec.encodeDescriptorList(descriptors))
            }
            AddonContract.METHOD_DESCRIBE -> {
                val handler = AddonRegistry.find(addonId(extras)) ?: return null
                jsonBundle(AddonCodec.encode(handler.describe(appContext, effectiveLocaleTag)))
            }
            AddonContract.METHOD_STATUS -> {
                val handler = AddonRegistry.find(addonId(extras)) ?: return null
                jsonBundle(AddonCodec.encode(handler.status(appContext, effectiveLocaleTag)))
            }
            AddonContract.METHOD_ACTION -> {
                val handler = AddonRegistry.find(addonId(extras)) ?: return null
                val actionId = extras?.getString(AddonContract.EXTRA_ACTION_ID)
                if (actionId.isNullOrBlank()) return null
                val input = extras?.getString(AddonContract.EXTRA_INPUT)
                val response = handler.performAction(
                    appContext,
                    actionId,
                    input,
                    effectiveLocaleTag
                )
                jsonBundle(AddonCodec.encode(response))
            }
            AddonContract.METHOD_STOP -> {
                val handler = AddonRegistry.find(addonId(extras)) ?: return null
                handler.stop(appContext)
                jsonBundle("{}")
            }
            else -> null
        }
    }

    private fun addonId(extras: Bundle?): String? =
        extras?.getString(AddonContract.EXTRA_ADDON_ID)

    private fun jsonBundle(json: String): Bundle = Bundle().apply {
        putString(AddonContract.RESULT_JSON, json)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
