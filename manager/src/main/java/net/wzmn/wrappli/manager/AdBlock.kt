package net.wzmn.wrappli.manager

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.wzmn.wrappli.webmanifest.AdRulesFile
import net.wzmn.wrappli.webmanifest.DomainSet
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ad and tracker blocking for all apps: off until the user turns it on.
 *
 * The lists are the ones RethinkDNS offers: its public catalog (serverless-dns/blocklists on
 * GitHub, MPL-2.0) names each list and where its authors publish it, and Wrappli downloads the
 * chosen ones from there. Starts with the catalog's "recommended" lists, as RethinkDNS does, plus
 * Fanboy's Annoyance List (pop-ups and overlays, which the recommended lists leave; a user's report).
 * Besides, EasyList's page rules always come along (and its list for the phone's language), which a DNS
 * blocker cannot use: they hide the empty boxes ads leave.
 *
 * Nothing is downloaded on its own: only when the user turns this on, opens the list choice
 * (the catalog), or taps "Update now". The apps get the result from [ShellLinkProvider] when they
 * start: `domains.bin` ([DomainSet]) and the page rules, ready to be mapped by all of them
 * ([AdRulesFile]) and as text (`filters.txt`, for apps made before that file, or when it cannot be read).
 */
object AdBlock {
    const val CATALOG_URL = "https://raw.githubusercontent.com/serverless-dns/blocklists/main/config.json"
    const val CATALOG_PAGE = "https://github.com/serverless-dns/blocklists"

    private const val EASYLIST = "https://easylist.to/easylist/easylist.txt"
    /** AdGuard's "Mobile App Banners" (GPL-3.0): the sites' own "get our app" banners and sheets, in uBlock's syntax. */
    private const val APP_BANNERS = "https://filters.adtidy.org/extension/ublock/filters/20.txt"

    /** EasyList's lists for one language, by the phone's languages. */
    private val REGIONAL = mapOf(
        "he" to "https://raw.githubusercontent.com/easylist/EasyListHebrew/master/EasyListHebrew.txt",
        "iw" to "https://raw.githubusercontent.com/easylist/EasyListHebrew/master/EasyListHebrew.txt",
        "de" to "https://easylist.to/easylistgermany/easylistgermany.txt",
        "it" to "https://easylist-downloads.adblockplus.org/easylistitaly.txt",
        "nl" to "https://easylist-downloads.adblockplus.org/easylistdutch.txt",
        "zh" to "https://easylist-downloads.adblockplus.org/easylistchina.txt",
    )

    private fun pageRuleLists(): List<String> {
        val langs = android.os.LocaleList.getDefault().let { l -> (0 until l.size()).map { l[it].language } }
        return (listOf(EASYLIST, APP_BANNERS) + langs.mapNotNull { REGIONAL[it] }).distinct()
    }

    /** Lists chosen from the start besides the catalog's "recommended" ones, by their catalog name. */
    private val EXTRA_DEFAULTS = setOf("Fanboy's Annoyance List")

    /** The lists used until the user chooses: RethinkDNS's recommendation and [EXTRA_DEFAULTS]. */
    fun defaults(catalog: List<Entry>): Set<String> =
        catalog.filter { "recommended" in it.packs || it.name in EXTRA_DEFAULTS }.map { it.name }.toSet()

    /** One list of the catalog (some have more than one file). */
    class Entry(val name: String, val group: String, val project: String, val files: List<Pair<String, String>>, val packs: List<String>, val levels: List<Int>) {
        fun level(pack: String): Int? = packs.indexOf(pack).takeIf { it >= 0 }?.let { levels.getOrNull(it) ?: 0 }
    }

    class State(
        val enabled: Boolean = false,
        val pageRules: Boolean = true,
        val chosen: Set<String> = emptySet(),
        val updatedAt: Long = 0,
        val domains: Int = 0,
        val rules: Int = 0,
        val busy: String? = null,
        val error: String? = null,
        val catalog: List<Entry> = emptyList(),
        /** The chosen lists changed since the last download. */
        val stale: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> get() = _state

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("adblock", Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.filesDir, "adblock")
    fun domainsFile(ctx: Context) = File(dir(ctx), "domains.bin")
    fun filtersFile(ctx: Context) = File(dir(ctx), "filters.txt")
    fun rulesFile(ctx: Context) = File(dir(ctx), "rules${AdRulesFile.FORMAT}.bin")
    private fun catalogFile(ctx: Context) = File(dir(ctx), "catalog.json")

    /** Held while the page rules' two files are written. */
    private val rulesLock = Any()
    @Volatile private var makingRules = false

    /** Makes the apps' rules file from the text, when there is none yet: lists of an earlier Wrappli, or another format. */
    fun makeRules(ctx: Context) {
        val app = ctx.applicationContext
        if (makingRules || !filtersFile(app).isFile || rulesFile(app).isFile) return
        makingRules = true
        Thread {
            runCatching {
                synchronized(rulesLock) {
                    if (rulesFile(app).isFile) return@synchronized
                    val tmp = File(dir(app), "rules.tmp")
                    val text = filtersFile(app).readText()
                    tmp.outputStream().use { AdRulesFile.write(text, it) }
                    dir(app).listFiles { f -> f.name.startsWith("rules") && f.name.endsWith(".bin") }?.forEach { it.delete() }
                    check(tmp.renameTo(rulesFile(app)))
                }
            }.onFailure { android.util.Log.w("Wrappli", "ad blocking: cannot make the rules file", it) }
            makingRules = false
        }.start()
    }

    fun load(ctx: Context) {
        makeRules(ctx)
        val p = prefs(ctx)
        val catalog = _state.value.catalog.ifEmpty { runCatching { parseCatalog(catalogFile(ctx).readText()) }.getOrDefault(emptyList()) }
        _state.value = _state.value.let { s ->
            State(
                enabled = p.getBoolean("enabled", false),
                pageRules = p.getBoolean("pageRules", true),
                chosen = p.getStringSet("chosen", null) ?: emptySet(),
                updatedAt = p.getLong("updatedAt", 0),
                domains = p.getInt("domains", 0),
                rules = p.getInt("rules", 0),
                busy = s.busy, error = s.error, catalog = catalog,
                stale = p.getBoolean("stale", false),
            )
        }
    }

    /** What the apps get: 0 = off (or nothing downloaded yet). */
    fun version(ctx: Context): Long {
        val p = prefs(ctx)
        val any = domainsFile(ctx).isFile || filtersFile(ctx).isFile
        return if (p.getBoolean("enabled", false) && any) p.getLong("updatedAt", 0) else 0
    }

    fun isOn(ctx: Context) = prefs(ctx).getBoolean("enabled", false)

    /**
     * Once: apps' "Block ads" switches used to be on by default even while ad blocking was off in
     * Wrappli, so they blocked nothing. With it off, turn them off, so turning one on (which asks to
     * turn on ad blocking in Wrappli) means something.
     */
    fun clearIdleSwitches(ctx: Context) {
        val p = prefs(ctx)
        if (p.getBoolean("idleSwitchesCleared", false)) return
        if (!isOn(ctx)) for (r in AppStore.all(ctx)) if (r.blockAds != false) AppStore.save(ctx, r.copy(blockAds = false))
        p.edit().putBoolean("idleSwitchesCleared", true).apply()
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        load(ctx)
        if (on && version(ctx) == 0L) update(ctx) else tellApps(ctx)
    }

    /**
     * Tells the installed apps that ad blocking changed (turned on or off, new lists), so an app
     * open meanwhile picks it up at once rather than on its next return to the front.
     */
    private fun tellApps(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            for (r in runCatching { AppStore.all(app) }.getOrDefault(emptyList())) runCatching {
                app.sendBroadcast(android.content.Intent(SiteReports.ACTION_CONFIG).setClassName(r.packageName, SiteReports.READ_SITE_RECEIVER))
            }
        }.start()
    }

    fun setChosen(ctx: Context, names: Set<String>) {
        prefs(ctx).edit().putStringSet("chosen", names).putBoolean("stale", true).apply()
        load(ctx)
    }

    /** Downloads RethinkDNS's catalog (for the list choice), on a worker thread. */
    fun fetchCatalog(ctx: Context) {
        val app = ctx.applicationContext
        if (_state.value.busy != null) return
        busy(app.getString(R.string.core_ab_getting_lists))
        Thread {
            val error = runCatching {
                val text = get(app, CATALOG_URL).use { it.readBytes().toString(Charsets.UTF_8) }
                val list = parseCatalog(text)
                check(list.size > 10) { app.getString(R.string.core_ab_catalog_empty) }
                dir(app).mkdirs()
                catalogFile(app).writeText(text)
                _state.value = State(catalog = list)
            }.exceptionOrNull()?.let { describe(app, it) }
            done(app, error)
        }.start()
    }

    /** Downloads the chosen lists again and builds what the apps use, on a worker thread. */
    fun update(ctx: Context) {
        val app = ctx.applicationContext
        if (_state.value.busy != null) return
        busy(app.getString(R.string.core_ab_starting))
        Thread {
            val error = runCatching { build(app) }.exceptionOrNull()?.let { describe(app, it) }
            done(app, error)
        }.start()
    }

    private fun build(ctx: Context) {
        val p = prefs(ctx)
        var catalog = _state.value.catalog
        if (catalog.isEmpty()) {
            busy(ctx.getString(R.string.core_ab_getting_lists))
            val text = get(ctx, CATALOG_URL).use { it.readBytes().toString(Charsets.UTF_8) }
            catalog = parseCatalog(text)
            dir(ctx).mkdirs()
            catalogFile(ctx).writeText(text)
        }
        // First time: the default lists.
        val chosenNames = p.getStringSet("chosen", null) ?: defaults(catalog).also {
            p.edit().putStringSet("chosen", it).apply()
        }
        val chosen = catalog.filter { it.name in chosenNames }
        val domains = DomainSet.Builder()
        val filters = StringBuilder()
        val failed = ArrayList<String>()
        val files = chosen.flatMap { e -> e.files.map { e to it } }
        files.forEachIndexed { i, (e, file) ->
            busy(ctx.getString(R.string.core_ab_downloading, i + 1, files.size, e.name))
            val (format, url) = file
            runCatching {
                get(ctx, url).bufferedReader().useLines { lines ->
                    if (format == "abp") lines.forEach { line ->
                        // Whole-domain rules go with the domains; the rest (paths, page rules) to the filters.
                        if (!domains.addLine(line, "abp")) filters.append(line).append('\n')
                    } else lines.forEach { domains.addLine(it, format) }
                }
            }.onFailure { failed += e.name }
        }
        val pageRules = pageRuleLists()
        pageRules.forEachIndexed { i, url ->
            busy(ctx.getString(R.string.core_ab_downloading_rules, i + 1, pageRules.size))
            runCatching { filters.append(get(ctx, url).use { it.readBytes().toString(Charsets.UTF_8) }).append('\n') }.onFailure { failed += "EasyList" }
        }
        busy(ctx.getString(R.string.core_ab_preparing))
        check(domains.count > 0 || filters.isNotEmpty()) { if (failed.isNotEmpty()) ctx.getString(R.string.core_ab_could_not_download, failed.joinToString()) else ctx.getString(R.string.core_ab_no_list) }
        dir(ctx).mkdirs()
        val tmpD = File(dir(ctx), "domains.tmp")
        val unique = tmpD.outputStream().use { domains.write(it) }
        val rules = synchronized(rulesLock) {
            val text = filters.toString()
            val tmpF = File(dir(ctx), "filters.tmp")
            tmpF.writeText(text)
            val tmpR = File(dir(ctx), "rules.tmp")
            val n = tmpR.outputStream().use { AdRulesFile.write(text, it) }
            // The old rules go first: stopped midway, there is none, and it is made from the text ([makeRules]).
            rulesFile(ctx).delete()
            check(tmpD.renameTo(domainsFile(ctx)) && tmpF.renameTo(filtersFile(ctx)) && tmpR.renameTo(rulesFile(ctx))) { ctx.getString(R.string.core_ab_cannot_save) }
            n
        }
        p.edit().putLong("updatedAt", System.currentTimeMillis()).putInt("domains", unique).putInt("rules", rules).putBoolean("stale", false).apply()
        if (failed.isNotEmpty()) throw Partial(ctx.getString(R.string.core_ab_partial, failed.distinct().joinToString()))
    }

    private class Partial(message: String) : Exception(message)

    private fun busy(text: String) { _state.value = _state.value.let { State(it.enabled, it.pageRules, it.chosen, it.updatedAt, it.domains, it.rules, text, null, it.catalog, it.stale) } }

    private fun done(ctx: Context, error: String?) {
        _state.value = _state.value.let { State(catalog = it.catalog) }
        load(ctx)
        _state.value = _state.value.let { State(it.enabled, it.pageRules, it.chosen, it.updatedAt, it.domains, it.rules, null, error, it.catalog, it.stale) }
        tellApps(ctx)
    }

    private fun describe(ctx: Context, t: Throwable) = when (t) {
        is Partial -> t.message
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> ctx.getString(R.string.core_ab_no_connection)
        else -> t.message ?: t.javaClass.simpleName
    }

    private fun get(ctx: Context, url: String): java.io.InputStream {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        if (c.responseCode != 200) { c.disconnect(); error(ctx.getString(R.string.core_ab_answered, URL(url).host, c.responseCode)) }
        return c.inputStream
    }

    fun parseCatalog(text: String): List<Entry> {
        val conf = JSONObject(text).getJSONArray("conf")
        fun strings(v: Any?): List<String> = when (v) { is JSONArray -> (0 until v.length()).map { v.optString(it) }; is String -> listOf(v); else -> emptyList() }
        return (0 until conf.length()).mapNotNull { i ->
            val o = conf.optJSONObject(i) ?: return@mapNotNull null
            val urls = strings(o.opt("url"))
            val formats = strings(o.opt("format"))
            val files = urls.mapIndexedNotNull { k, u -> u.takeIf { it.startsWith("https://") }?.let { (formats.getOrNull(k) ?: formats.firstOrNull() ?: "domains") to it } }
            val packs = strings(o.opt("pack"))
            if (files.isEmpty() || "ignore" in packs || "dead" in packs) return@mapNotNull null
            val levels = o.optJSONArray("level")?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: emptyList()
            Entry(o.optString("vname").ifBlank { "List ${i + 1}" }, o.optString("group"), o.optString("subg"), files, packs, levels)
        }.distinctBy { it.name }
    }
}
