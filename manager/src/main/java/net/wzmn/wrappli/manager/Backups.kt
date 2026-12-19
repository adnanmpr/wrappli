package net.wzmn.wrappli.manager

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import net.wzmn.wrappli.apkengine.BackupFile
import net.wzmn.wrappli.apkengine.SigningKey
import net.wzmn.wrappli.webmanifest.Json

/**
 * Backup and restore of the signing key and of the manager's records of all apps (name, address,
 * colors, icons, settings), as one password-protected file. Also Wrappli's own settings (theme,
 * order of the apps, ad blocking) and, from each app that answers, what it keeps itself that is
 * a setting: what was allowed or refused for each site, text size and zoom ([AppSiteData]).
 * Not in it: sign-ins, cookies and the sites' own data (Wrappli cannot reach them), and trusted
 * certificates (a decision about one certificate, to be taken again on the new phone).
 *
 * The extra parts are files beside the records, named so that an older Wrappli, which takes only
 * `<package>.json` files that read as records, skips them.
 */
object Backups {
    sealed interface RestoreResult {
        /** @param missing apps from the backup that are not on this phone. */
        class Restored(val count: Int, val missing: List<AppRecord>) : RestoreResult
        /** Apps on this phone are signed with a different key than the backup's. */
        class KeyConflict(val apps: List<String>) : RestoreResult
    }

    private const val PREFS = "wrappli-manager"
    private const val KEY_LAST_BACKUP = "lastBackup"

    fun create(ctx: Context, password: CharArray): ByteArray {
        val key = KeyRepository.getOrCreate(ctx)
        val files = AppStore.exportFiles(ctx).toMutableMap()
        files[SETTINGS_FILE] = Json.write(managerSettings(ctx)).toByteArray()
        for (r in AppStore.all(ctx)) {
            if (!isInstalled(ctx, r.packageName)) continue
            val d = AppSiteData.load(ctx, r.packageName) ?: continue
            files[r.packageName + SITE_DATA_SUFFIX] = Json.write(siteDataJson(d)).toByteArray()
        }
        return BackupFile.write(BackupFile.Contents(key, files), password)
    }

    private const val SETTINGS_FILE = "wrappli-settings.json"
    private const val SITE_DATA_SUFFIX = ".sitedata.json"

    private fun managerSettings(ctx: Context): Map<String, Any?> {
        AdBlock.load(ctx)
        val ads = AdBlock.state.value
        return mapOf(
            "theme" to ThemeSetting.value,
            "appOrder" to AppOrder.get(ctx),
            "adBlock" to ads.enabled,
            "adBlockLists" to ads.chosen.sorted(),
            "otherApps" to OtherAppLinks.forBackup(ctx),
        )
    }

    private fun restoreManagerSettings(ctx: Context, m: Map<String, Any?>) {
        (m["theme"] as? String)?.takeIf { it in listOf(ThemeSetting.SYSTEM, ThemeSetting.LIGHT, ThemeSetting.DARK) }?.let { ThemeSetting.set(ctx, it) }
        (m["appOrder"] as? List<*>)?.filterIsInstance<String>()?.let { AppOrder.set(ctx, it) }
        (m["adBlockLists"] as? List<*>)?.filterIsInstance<String>()?.takeIf { it.isNotEmpty() }?.let { AdBlock.setChosen(ctx, it.toSet()) }
        (m["otherApps"] as? Map<*, *>)?.let { OtherAppLinks.fromBackup(ctx, it) }
        // On: the lists are downloaded now, as when it is turned on by hand.
        (m["adBlock"] as? Boolean)?.let { AdBlock.setEnabled(ctx, it) }
    }

    private fun siteDataJson(d: AppSiteData.Data) = mapOf(
        "permissions" to d.permissions.map { mapOf("key" to it.key, "allow" to it.allowed) },
        "textZoom" to d.textZoom,
        "forceZoom" to d.forceZoom,
    )

    /** Hands an app its site decisions and text size from a backup. @return false if it did not answer. */
    private fun applySiteData(ctx: Context, pkg: String, m: Map<String, Any?>): Boolean {
        val text = AppSiteData.setText(ctx, pkg, (m["textZoom"] as? Number)?.toInt(), m["forceZoom"] as? Boolean)
        if (!text) return false
        for (p in (m["permissions"] as? List<*>).orEmpty()) {
            val o = p as? Map<*, *> ?: continue
            val key = o["key"] as? String ?: continue
            val allow = o["allow"] as? Boolean ?: continue
            AppSiteData.setPermission(ctx, pkg, key, allow)
        }
        return true
    }

    /** Site decisions from a backup, waiting for their app to be installed. */
    private fun pendingDir(ctx: Context) = java.io.File(ctx.filesDir, "restored-sitedata")

    /**
     * An app was installed: if a restored backup holds its site decisions and text size, they are
     * handed to it now (once). Blocking: call off the main thread.
     */
    fun applyPendingSiteData(ctx: Context, pkg: String) {
        val f = java.io.File(pendingDir(ctx), pkg + SITE_DATA_SUFFIX)
        if (!f.isFile) return
        val m = runCatching { Json.parseObject(f.readText()) }.getOrNull()
        if (m == null || applySiteData(ctx, pkg, m)) f.delete()
    }

    fun markDone(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_BACKUP, System.currentTimeMillis()).apply()

    /** 0 when there was never a backup. */
    fun lastBackup(ctx: Context): Long = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_BACKUP, 0)

    private const val KEY_HIDDEN_MISSING = "hiddenMissing"

    fun hiddenMissing(ctx: Context): Set<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_HIDDEN_MISSING, emptySet()).orEmpty()

    fun setMissingHidden(ctx: Context, pkg: String, hidden: Boolean) {
        val now = hiddenMissing(ctx).let { if (hidden) it + pkg else it - pkg }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_HIDDEN_MISSING, now).apply()
    }

    /** @throws BackupFile.WrongPassword, BackupFile.NotABackup */
    fun restore(ctx: Context, bytes: ByteArray, password: CharArray): RestoreResult {
        val contents = BackupFile.read(bytes, password)
        val local = KeyRepository.existing(ctx)
        if (local != null && local.certificateSha256 != contents.key.certificateSha256) {
            // Taking the backup's key would leave the apps made with this phone's key without
            // updates. Only allowed when no such app is installed.
            val signedLocally = installedShells(ctx).filter { signedWith(ctx, it, local) }
            if (signedLocally.isNotEmpty()) return RestoreResult.KeyConflict(signedLocally.map { label(ctx, it) })
        }
        if (local == null || local.certificateSha256 != contents.key.certificateSha256) KeyRepository.replace(ctx, contents.key)
        val records = AppStore.importFiles(ctx, contents.files)
        contents.files[SETTINGS_FILE]?.let { b -> runCatching { Json.parseObject(b.decodeToString()) }.getOrNull()?.let { restoreManagerSettings(ctx, it) } }
        for (r in records) {
            val data = contents.files[r.packageName + SITE_DATA_SUFFIX] ?: continue
            val dir = pendingDir(ctx).apply { mkdirs() }
            java.io.File(dir, r.packageName + SITE_DATA_SUFFIX).writeBytes(data)
            // Installed already: now; otherwise once it is ([applyPendingSiteData] from the installer).
            if (isInstalled(ctx, r.packageName)) applyPendingSiteData(ctx, r.packageName)
        }
        val missing = records.filter { !isInstalled(ctx, it.packageName) }
        return RestoreResult.Restored(records.size, missing)
    }

    /** Every generated app on the phone, recorded or not (they all answer the shell action). */
    private fun installedShells(ctx: Context): List<String> =
        ctx.packageManager.queryIntentActivities(Intent(ACTION_SHELL), 0).map { it.activityInfo.packageName }.distinct()

    private fun signedWith(ctx: Context, pkg: String, key: SigningKey): Boolean {
        val sha = key.certificate.encoded.let { java.security.MessageDigest.getInstance("SHA-256").digest(it) }
        return ctx.packageManager.hasSigningCertificate(pkg, sha, PackageManager.CERT_INPUT_SHA256)
    }

    private fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun isInstalled(ctx: Context, pkg: String) = try {
        ctx.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private const val ACTION_SHELL = "net.wzmn.wrappli.action.SHELL"
}
