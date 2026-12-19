package net.wzmn.wrappli.manager

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import java.io.File

/**
 * What an extension shared by all the apps saves (chrome.storage "local" and "sync"), kept once here
 * instead of in each app. The apps keep a copy of the small values in memory and ask for the rest
 * ([ShellLinkProvider] "extData"); after each change the others are told ([changed]) and read it again.
 *
 * An area is one JSON file, as in the apps: small values as they are, large ones (`__wxLarge`) as the
 * name and number of files they were cut into, written by the app itself through a descriptor.
 */
object ExtensionData {
    private const val LARGE = "__wxLarge"
    private val AREAS = setOf("local", "sync")
    /** A large value no longer named stays this long: an app may be reading it, or still writing the rest of it. */
    private const val KEEP_MS = 10 * 60_000L

    private fun dir(ctx: Context, id: String) = File(File(ctx.filesDir, "extensions-shared"), id)
    private fun areaFile(ctx: Context, id: String, area: String) = File(dir(ctx, id), "$area.json")
    private fun piece(ctx: Context, id: String, area: String, value: String, i: Int): File {
        require(value.matches(Regex("[0-9a-f]{32}")) && i in 0..100_000)
        return File(File(dir(ctx, id), "large"), "$area.$value.$i")
    }

    /** Only one that is on in the asking app; only the areas kept here; changes only while it is shared. */
    fun call(ctx: Context, caller: String, extras: Bundle): Bundle? {
        val id = extras.getString("id").orEmpty()
        val area = extras.getString("area").orEmpty()
        if (!ExtensionStore.isValidId(id) || area !in AREAS || !ExtensionStore.isOn(ctx, caller, id)) return null
        // Read also once no longer shared: each app then takes its copy back.
        val writes = extras.getString("op") == "change" || extras.getBoolean("write")
        if (writes && !ExtensionStore.isShared(ctx, id)) return null
        return when (extras.getString("op")) {
            "read" -> Bundle().apply {
                val f = areaFile(ctx, id, area)
                putBoolean("exists", f.isFile)
                if (f.isFile) putParcelable("file", ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
            }
            "piece" -> Bundle().apply {
                val f = piece(ctx, id, area, extras.getString("value").orEmpty(), extras.getInt("i"))
                val write = extras.getBoolean("write")
                if (write) f.parentFile?.mkdirs()
                if (write || f.isFile) putParcelable("file", ParcelFileDescriptor.open(f,
                    if (write) ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE else ParcelFileDescriptor.MODE_READ_ONLY))
            }
            "change" -> { change(ctx, caller, id, area, JSONObject(extras.getString("change") ?: return null)); Bundle() }
            else -> null
        }
    }

    /** [c]: `set` (values), `large` (key → {id, n}), `remove` (keys). */
    private fun change(ctx: Context, caller: String, id: String, area: String, c: JSONObject) {
        synchronized(this) {
            val f = areaFile(ctx, id, area)
            val all = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
            val large = all.optJSONObject(LARGE) ?: JSONObject()
            c.optJSONObject("set")?.let { s -> for (k in s.keys()) { all.put(k, s.get(k)); large.remove(k) } }
            c.optJSONObject("large")?.let { l -> for (k in l.keys()) { all.remove(k); large.put(k, l.getJSONObject(k)) } }
            c.optJSONArray("remove")?.let { r -> for (i in 0 until r.length()) { all.remove(r.getString(i)); large.remove(r.getString(i)) } }
            all.remove(LARGE)
            if (large.length() > 0) all.put(LARGE, large)
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            tmp.writeText(all.toString())
            if (!tmp.renameTo(f)) throw java.io.IOException("cannot write ${f.name}")
            sweep(ctx, id, area, large)
        }
        changed(ctx, caller, id, area)
    }

    /** Pieces of values no longer named (replaced, removed, or never finished), once nobody can still be using them. */
    private fun sweep(ctx: Context, id: String, area: String, large: JSONObject) {
        val used = large.keys().asSequence().map { large.getJSONObject(it).optString("id") }.toSet()
        val old = System.currentTimeMillis() - KEEP_MS
        File(dir(ctx, id), "large").listFiles().orEmpty()
            .filter { it.name.startsWith("$area.") && it.name.split('.')[1] !in used && it.lastModified() < old }
            .forEach { it.delete() }
    }

    /** The apps that have it read the area again; [caller] knows already. */
    private fun changed(ctx: Context, caller: String, id: String, area: String) {
        ctx.contentResolver.notifyChange(uri(ctx, id).buildUpon().appendPath(area).appendQueryParameter("by", caller).build(), null)
    }

    private fun uri(ctx: Context, id: String) = Uri.parse("content://${ctx.packageName}.link/ext/$id")

    /** Turned on again, or removed: what was kept from before goes. On again, the first app to start it gives its own. */
    fun clear(ctx: Context, id: String) {
        require(ExtensionStore.isValidId(id))
        synchronized(this) { dir(ctx, id).deleteRecursively() }
    }
}
