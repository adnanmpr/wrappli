package net.wzmn.wrappli.shell

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle

/**
 * Calls into the manager's `ShellLinkProvider`, after checking that the provider belongs to the
 * manager named in the config and that it is signed with the certificate recorded there.
 * Blocking: call from a worker thread.
 */
class ManagerLink(private val context: Context, private val config: ShellConfig) {

    /** The manager in the config is installed and signed with the recorded certificate. */
    fun isGenuine(): Boolean = try {
        val manager = config.managerPackage
        val cert = config.managerCertSha256?.let(::hexToBytes)
        manager != null && cert != null && context.packageManager.hasSigningCertificate(manager, cert, PackageManager.CERT_INPUT_SHA256)
    } catch (_: Exception) {
        false
    }

    /** The manager's provider, for change notices ([android.content.ContentResolver.registerContentObserver]). */
    val authority: String? get() = config.managerPackage?.takeIf { isGenuine() }?.let { "$it.link" }

    fun call(method: String, extras: Bundle = Bundle()): Bundle? {
        val pm = context.packageManager
        val manager = config.managerPackage ?: return null
        val authority = "$manager.link"
        return try {
            val provider = pm.resolveContentProvider(authority, 0) ?: return null
            if (provider.packageName != manager) return null
            val cert = hexToBytes(config.managerCertSha256 ?: return null) ?: return null
            if (!pm.hasSigningCertificate(manager, cert, PackageManager.CERT_INPUT_SHA256)) return null
            context.contentResolver.call(Uri.parse("content://$authority"), method, null, extras)
        } catch (_: Exception) {
            null
        }
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return try {
            ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        } catch (_: NumberFormatException) {
            null
        }
    }
}
