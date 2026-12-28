package net.wzmn.wrappli.manager

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Icon

/**
 * Icons of the apps on the phone's home screen, as pinned shortcuts made by the manager (the
 * system asks the user first). Installing an app puts it in the app list; the home screen is up
 * to the user, and this is the standard way to offer it.
 */
object HomeScreen {
    fun supported(ctx: Context): Boolean = ctx.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    /** Asks the launcher to add [r]'s icon to the home screen; false when it cannot. */
    fun request(ctx: Context, r: AppRecord): Boolean {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported) return false
        val info = shortcut(ctx, r) ?: return false
        return runCatching { sm.requestPinShortcut(info, null) }.getOrDefault(false)
    }

    /** After a rebuild: the home screen icon follows the app's new name and icon. */
    fun update(ctx: Context, r: AppRecord) {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
        if (sm.pinnedShortcuts.none { it.id == r.packageName }) return
        val info = shortcut(ctx, r) ?: return
        runCatching { sm.updateShortcuts(listOf(info)) }
    }

    /** The app was removed: its home screen icon is greyed out by the launcher. */
    fun disable(ctx: Context, pkg: String) {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
        runCatching { sm.disableShortcuts(listOf(pkg), ctx.getString(R.string.core_app_removed)) }
    }

    private fun shortcut(ctx: Context, r: AppRecord): ShortcutInfo? {
        val launch = ctx.packageManager.getLaunchIntentForPackage(r.packageName) ?: return null
        val builder = ShortcutInfo.Builder(ctx, r.packageName)
            .setShortLabel(r.label)
            .setIntent(launch.setAction(Intent.ACTION_MAIN))
        icon(ctx, r)?.let(builder::setIcon)
        return builder.build()
    }

    /** The same icon as the app's launcher icon: both layers drawn into one adaptive bitmap. */
    private fun icon(ctx: Context, r: AppRecord): Icon? {
        val png = AppStore.icon(ctx, r.packageName) ?: return null
        val layers = Icons.launcherIcon(png, r.iconMaskable, r.effectiveIconBackground, r.iconShape, r.iconBackground != null, r.iconScale, r.iconCutout, r.iconTint, r.iconTintMode)?.let { ThemedIcon.shown(ctx, it, r.minimalLook) } ?: return null
        val bg = BitmapFactory.decodeByteArray(layers.backgroundPng, 0, layers.backgroundPng.size) ?: return null
        val fg = BitmapFactory.decodeByteArray(layers.foregroundPng, 0, layers.foregroundPng.size) ?: return null
        val out = Bitmap.createBitmap(bg.width, bg.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawBitmap(bg, 0f, 0f, null); drawBitmap(fg, 0f, 0f, null) }
        return Icon.createWithAdaptiveBitmap(out)
    }
}
