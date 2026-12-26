package net.wzmn.wrappli.webmanifest

/**
 * A kind of file the site opens (manifest `file_handlers`): files of [mime] or with one of [exts]
 * (lower case, no dot) are handed to the page at [action] through `window.launchQueue`.
 */
data class FileHandler(
    val action: String,
    val mime: String,
    val exts: List<String>,
    /** The site takes a file in the page already open (`launch_handler`: focus-existing), without loading [action] over it. */
    val keepsPage: Boolean = false,
) {
    /** What the user's choice is kept by: the first extension, else the type. */
    val key: String get() = exts.firstOrNull() ?: mime

    /**
     * The types Android may give such a file: the site's own, Android's for its extensions ([typeOf]) and a
     * few known others. An extension Android does not know comes as a nameless file of any kind.
     */
    fun androidTypes(typeOf: (String) -> String?): Set<String> = buildSet {
        add(mime)
        for (e in exts) {
            val known = typeOf(e)?.lowercase()
            if (known != null) add(known)
            addAll(OTHER_NAMES[e].orEmpty())
            if (known == null && e !in OTHER_NAMES) add(ANY_FILE)
        }
    }

    companion object {
        const val MAX = 60
        const val ANY_FILE = "application/octet-stream"
        private val MIME = Regex("[a-z0-9][a-z0-9!#$&^_.+-]*/([a-z0-9][a-z0-9!#$&^_.+-]*|\\*)")
        private val EXT = Regex("[a-z0-9][a-z0-9_+-]{0,15}")

        /** Photoshop's files go by several names. */
        private val OTHER_NAMES = mapOf(
            "psd" to listOf("image/vnd.adobe.photoshop", "image/x-photoshop", "application/x-photoshop", "application/photoshop", "application/psd", "image/psd"),
        )

        /** The handler for a file called [name] of [type], as Android tells it: by its extension first. */
        fun of(list: List<FileHandler>, name: String?, type: String?): FileHandler? {
            val ext = name.orEmpty().substringAfterLast('.', "").lowercase()
            val t = type?.substringBefore(';')?.trim()?.lowercase()
            return list.firstOrNull { ext.isNotEmpty() && ext in it.exts }
                ?: list.firstOrNull { h -> t != null && t != ANY_FILE && (h.mime == t || h.exts.any { t in OTHER_NAMES[it].orEmpty() } || (h.mime.endsWith("/*") && t.startsWith(h.mime.dropLast(1)))) }
        }

        /** Manifest `file_handlers`: each action must be in the app's [scope]. */
        fun fromManifest(v: Any?, launchHandler: Any?, base: String, scope: String): List<FileHandler> {
            val mode = (launchHandler as? Map<*, *>)?.get("client_mode").let { m -> (m as? List<*>)?.firstOrNull() ?: m }
            return (v as? List<*>).orEmpty().flatMap { i ->
                val o = i as? Map<*, *> ?: return@flatMap emptyList()
                val action = Urls.resolve(base, o["action"] as? String)?.takeIf { Urls.within(it, scope) } ?: return@flatMap emptyList()
                (o["accept"] as? Map<*, *>).orEmpty().mapNotNull { (type, e) ->
                    val mime = (type as? String)?.trim()?.lowercase()?.takeIf(MIME::matches) ?: return@mapNotNull null
                    val exts = (e as? List<*> ?: listOf(e)).filterIsInstance<String>().map { it.trim().lowercase() }
                        .filter { it.startsWith(".") }.map { it.drop(1) }.filter(EXT::matches).distinct()
                    FileHandler(action, mime, exts, keepsPage = mode == "focus-existing")
                }
            }.distinctBy { it.key }.take(MAX)
        }

        fun toJson(list: List<FileHandler>): List<Map<String, Any?>> =
            list.map { mapOf("action" to it.action, "mime" to it.mime, "exts" to it.exts, "keepsPage" to it.keepsPage) }

        fun fromJson(v: Any?): List<FileHandler> = (v as? List<*>).orEmpty().mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            FileHandler(
                (o["action"] as? String)?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@mapNotNull null,
                (o["mime"] as? String)?.takeIf(MIME::matches) ?: return@mapNotNull null,
                (o["exts"] as? List<*>).orEmpty().filterIsInstance<String>().filter(EXT::matches), o["keepsPage"] == true,
            )
        }.distinctBy { it.key }.take(MAX)
    }
}
