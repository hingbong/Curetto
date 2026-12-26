package app.curetto.player.addon

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Verifies that an IPC caller or companion add-on package is signed with the host certificate.
 *
 * Uses [PackageManager.checkSignatures] so the platform validates full signer sets and key
 * rotation histories without relying on the deprecated `GET_SIGNATURES` flag.
 */
@Singleton
class AddonSignatureVerifier @Inject constructor(@ApplicationContext private val context: Context) {
    fun isTrustedCaller(callerUid: Int): Boolean {
        val ownUid = Process.myUid()
        if (callerUid == ownUid) return true
        return try {
            context.packageManager.checkSignatures(callerUid, ownUid) ==
                PackageManager.SIGNATURE_MATCH
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    fun isTrustedPackage(packageName: String): Boolean {
        if (packageName == context.packageName) return true
        return try {
            context.packageManager.checkSignatures(context.packageName, packageName) ==
                PackageManager.SIGNATURE_MATCH
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }
}
