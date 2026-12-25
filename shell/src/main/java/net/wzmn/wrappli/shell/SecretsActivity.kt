package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import net.wzmn.wrappli.shell.Secrets.say
import net.wzmn.wrappli.webmanifest.LinkDomains
import net.wzmn.wrappli.webmanifest.SecretsFile

/**
 * "Passwords and passkeys": what the app keeps for its sites, as one more page of its settings (opened from
 * them and from the page menu; Back returns there). Here and not in Wrappli, which cannot open them. One
 * unlock opens it; show, copy, change and delete; export all to a file under a password, and import.
 *
 * It cannot be photographed, and closes (the opened key wiped) when it is left, except while Android's file
 * picker is over it. Exported, for Wrappli's settings: it gives nothing to who opened it, and shows nothing
 * before the unlock.
 */
class SecretsActivity : Activity() {
    companion object {
        private const val REQUEST_EXPORT = 44
        private const val REQUEST_IMPORT = 45
        /** The file picker left open: how long the list stays opened behind it. */
        private const val PICKING_MS = 120_000L
    }

    private val main = Handler(Looper.getMainLooper())
    /** Opens what is kept. Null before the unlock, and while nothing is kept. */
    private var key: ByteArray? = null
    private var asked = false
    private var opened = false
    private var unlocking = false
    private var picking = false
    /** A file chosen for import before the screen was opened (Android had ended the app meanwhile). */
    private var toImport: ByteArray? = null
    /** What the file being chosen will hold: already encrypted, or for KeePassXC; and what to say then. */
    private var toWrite: Pair<ByteArray, String>? = null
    private val tooLong = Runnable { finish() }

    /** The pages, each over the one before it; the last is shown. */
    private val pages = ArrayList<() -> Unit>()
    private lateinit var title: TextView
    private lateinit var scroll: ScrollView
    private lateinit var box: LinearLayout
    private var listAt = 0
    private var leftAt = 0L
    private var onBack: Any? = null

    private class Colors(val back: Int, val text: Int, val dim: Int, val accent: Int)
    private val colors by lazy {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        // The colors of Wrappli's settings screens (Android's own, from the wallpaper).
        fun of(light: Int, dark: Int) = getColor(if (night) dark else light)
        when {
            Build.VERSION.SDK_INT >= 34 -> Colors(
                of(android.R.color.system_surface_light, android.R.color.system_surface_dark), of(android.R.color.system_on_surface_light, android.R.color.system_on_surface_dark),
                of(android.R.color.system_on_surface_variant_light, android.R.color.system_on_surface_variant_dark), of(android.R.color.system_primary_light, android.R.color.system_primary_dark))
            Build.VERSION.SDK_INT >= 31 -> Colors(
                of(android.R.color.system_neutral1_10, android.R.color.system_neutral1_900), of(android.R.color.system_neutral1_900, android.R.color.system_neutral1_100),
                of(android.R.color.system_neutral2_700, android.R.color.system_neutral2_200), of(android.R.color.system_accent1_600, android.R.color.system_accent1_200))
            night -> Colors(0xff141218.toInt(), 0xffe6e0e9.toInt(), 0xffcac4d0.toInt(), 0xffd0bcff.toInt())
            else -> Colors(0xfffef7ff.toInt(), 0xff1d1b20.toInt(), 0xff49454f.toInt(), 0xff6750a4.toInt())
        }
    }

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Appearance.wrap(AppLanguage.wrap(base)))

    override fun onCreate(savedInstanceState: Bundle?) {
        // First: this may be the app's first screen, and the lock counts them from their start.
        AppLock.install(application)
        super.onCreate(savedInstanceState)
        Appearance.applyTheme(this, ShellConfig.load(this))
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        @Suppress("DEPRECATION") window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        title = label("", 22f, colors.text).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPaddingRelative(dp(4), 0, dp(16), 0) }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            addView(ImageButton(this@SecretsActivity).apply {
                setImageResource(R.drawable.ic_back)
                imageTintList = ColorStateList.valueOf(colors.text)
                contentDescription = getString(R.string.go_back)
                background = themed(android.R.attr.selectableItemBackgroundBorderless)
                setOnClickListener { back() }
                TvRemote.markFocus(this, colors.text)
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(16)) }
        scroll = ScrollView(this).apply { addView(box) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.back)
            // No taps through another app's window.
            filterTouchesWhenObscured = true
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, dp(64)))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else @Suppress("DEPRECATION") v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                insets
            }
        })
        title.setText(R.string.sec_title)
    }

    override fun onResume() {
        super.onResume()
        main.removeCallbacks(tooLong)
        if (asked) return
        asked = true
        AppLock.whenOpen(this, "secrets") { enter() }
    }

    override fun onStart() {
        super.onStart()
        // The timer below stands still while the phone sleeps: the time itself is checked too.
        if (picking && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > PICKING_MS) { key?.fill(0); key = null; finish() }
    }

    override fun onStop() {
        leftAt = SystemClock.elapsedRealtime()
        // Under the file picker it waits, a while; under the phone's own PIN screen the answer decides.
        if (picking) main.postDelayed(tooLong, PICKING_MS)
        else if (!unlocking && !isChangingConfigurations) finish()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacks(tooLong)
        key?.fill(0)
        key = null
        super.onDestroy()
    }

    private fun enter() {
        if (!Secrets.available(this)) { say(this, getString(R.string.sec_no_lock)); finish(); return }
        fun start() {
            opened = true
            open(::list)
            toImport?.let { toImport = null; open { importPage(it) } }
        }
        if (Secrets.passwords(this).isEmpty() && Secrets.passkeys(this).isEmpty() && Secrets.never(this).isEmpty()) start()
        else unlock({ finish() }) { start() }
    }

    /** Asks for the fingerprint or screen lock, and keeps the opened key until the screen closes. */
    private fun unlock(refused: () -> Unit, then: (ByteArray) -> Unit) {
        unlocking = true
        Secrets.unlock(this, getString(R.string.sec_title), null, CancellationSignal(), { byUser ->
            unlocking = false
            if (!byUser) say(this, getString(R.string.pk_failed))
            refused()
        }) { k ->
            unlocking = false
            if (isFinishing || isDestroyed) return@unlock
            then(k.copyOf().also { key?.fill(0); key = it })
        }
    }

    // ---- Pages ----

    private fun open(page: () -> Unit) {
        if (pages.size == 1) listAt = scroll.scrollY
        pages += page
        render()
    }

    private fun back() {
        if (pages.size <= 1) { finish(); return }
        pages.removeAt(pages.size - 1)
        render()
    }

    private fun toList() {
        while (pages.size > 1) pages.removeAt(pages.size - 1)
        render()
    }

    private fun render() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(scroll.windowToken, 0)
        box.removeAllViews()
        val page: () -> Unit = pages[pages.size - 1]
        page()
        val y = if (pages.size == 1) listAt else 0
        scroll.post { scroll.scrollTo(0, y) }
        if (Build.VERSION.SDK_INT >= 33) {
            // Only while there is a page to go back to: else Back is Android's own, with its animation.
            val have = onBack as? OnBackInvokedCallback
            if (pages.size > 1 && have == null) onBack = OnBackInvokedCallback { back() }.also { onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) }
            else if (pages.size <= 1 && have != null) { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(have); onBack = null }
        }
    }

    @Deprecated("Used only below Android 13")
    override fun onBackPressed() { if (AppLock.isCovered(this)) moveTaskToBack(true) else back() }

    private fun list() {
        title.setText(R.string.sec_title)
        val passwords = Secrets.passwords(this).sortedWith(compareBy({ Passwords.hostOf(it.origin) }, { it.user }))
        val passkeys = Secrets.passkeys(this).sortedWith(compareBy({ it.rpId }, { it.userName }))
        val never = Secrets.never(this).sorted()
        if (passwords.isEmpty() && passkeys.isEmpty()) text(getString(R.string.sec_empty))
        if (key != null && passwords.isNotEmpty()) { head(R.string.pw_title); for (p in passwords) row(Passwords.hostOf(p.origin), p.user, next = true) { open { password(p, false) } } }
        if (key != null && passkeys.isNotEmpty()) { head(R.string.pk_title); for (p in passkeys) row(p.rpId, p.userName, next = true) { open { passkey(p) } } }
        if (key != null && never.isNotEmpty()) { head(R.string.pw_never_for); for (o in never) row(Passwords.hostOf(o)) { again(o) } }
        line()
        if (key != null && (passwords.isNotEmpty() || passkeys.isNotEmpty())) row(getString(R.string.pk_export)) { open(::exportPage) }
        row(getString(R.string.pk_import)) { pick(REQUEST_IMPORT, Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")) }
    }

    private fun password(p: Secrets.Password, shown: Boolean) {
        fun opened(): SecretsFile.Password? = runCatching { Secrets.open(p, key!!) }.getOrElse { say(this, getString(R.string.pk_failed)); null }
        title.text = Passwords.hostOf(p.origin)
        if (p.user.isNotEmpty()) value(R.string.pw_user, p.user)
        val clear: String? = if (shown) opened()?.password else null
        value(R.string.pk_password, clear ?: "••••••••", mono = clear != null)
        line()
        if (clear == null) row(getString(R.string.pw_show)) { pages[pages.size - 1] = { password(p, true) }; render() }
        row(getString(R.string.pw_copy)) {
            opened()?.let { e ->
                val clip = ClipData.newPlainText("", e.password)
                // Not shown in the preview, nor kept by keyboards that respect it.
                clip.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                if (Build.VERSION.SDK_INT < 33) say(this, getString(R.string.pw_copied))
            }
        }
        row(getString(R.string.pw_edit)) { opened()?.let { e -> open { edit(p, e) } } }
        row(getString(R.string.pk_delete)) {
            confirm(R.string.pw_delete_title, getString(R.string.pw_delete_text, Passwords.hostOf(p.origin), p.user), R.string.pk_delete) {
                Secrets.savePasswords(this, Secrets.passwords(this).filterNot { it.origin == p.origin && it.user == p.user })
                toList()
            }
        }
    }

    private fun edit(p: Secrets.Password, e: SecretsFile.Password) {
        title.text = Passwords.hostOf(p.origin)
        val user = field(R.string.pw_user, secret = false).apply { setText(e.user) }
        val password = field(R.string.pk_password, secret = false).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; setText(e.password) }
        button(R.string.pw_save) {
            if (password.length() == 0) return@button
            val name = user.text.toString().trim()
            if (name != p.user && Secrets.passwords(this).any { it.origin == p.origin && it.user == name }) { user.error = getString(R.string.pw_name_taken); return@button }
            val new = runCatching { Secrets.close(SecretsFile.Password(e.origin, name, password.text.toString(), System.currentTimeMillis()), key!!) }.getOrNull()
            val ok = new != null && Secrets.savePasswords(this, Secrets.merged(Secrets.passwords(this).filterNot { it.origin == p.origin && it.user == p.user }, listOf(new)))
            if (!ok) return@button say(this, getString(R.string.pk_failed))
            // Back to this password's page, as it is now.
            pages.removeAt(pages.size - 1)
            pages[pages.size - 1] = { password(new!!, false) }
            render()
        }
    }

    private fun passkey(p: Secrets.Passkey) {
        title.text = p.rpId
        if (p.userName.isNotEmpty()) value(R.string.pw_user, p.userName)
        line()
        row(getString(R.string.pk_keepass)) {
            confirm(R.string.pk_keepass, getString(R.string.pk_keepass_text, p.rpId), R.string.pk_continue) {
                val bytes = runCatching { SecretsFile.forKeePass(Secrets.open(p, key!!)) }.getOrNull() ?: return@confirm say(this, getString(R.string.pk_failed))
                toWrite = bytes to getString(R.string.pk_exported, 1)
                create("${p.rpId}.passkey")
            }
        }
        row(getString(R.string.pk_delete)) {
            confirm(R.string.pk_delete_title, getString(R.string.pk_delete_text, p.rpId, p.userName), R.string.pk_delete) {
                Secrets.savePasskeys(this, Secrets.passkeys(this).filter { it.id != p.id })
                toList()
            }
        }
    }

    private fun again(origin: String) = confirm(Passwords.hostOf(origin), getString(R.string.pw_again_text), R.string.pw_again) {
        Secrets.setNever(this, Secrets.never(this) - origin)
        render()
    }

    // ---- Out to a file, and in ----

    @Suppress("DEPRECATION")
    private fun pick(request: Int, i: Intent) {
        Secrets.expectTrip()
        picking = true
        try { startActivityForResult(i.addCategory(Intent.CATEGORY_OPENABLE), request) }
        catch (_: ActivityNotFoundException) { picking = false; Secrets.tripOver(); toWrite = null; say(this, getString(R.string.pk_failed)); return }
        // It did not open after all: the app was not left, and the next time it is counts.
        main.postDelayed({ if (picking && hasWindowFocus()) { picking = false; Secrets.tripOver() } }, 3000)
    }

    private fun create(name: String) = pick(REQUEST_EXPORT, Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, name))

    private fun exportPage() = askPassword(R.string.pk_export_title, R.string.pk_export_help, twice = true) { password, failed ->
        val k = key ?: return@askPassword failed(R.string.pk_failed)
        // One that cannot be read must not keep the others in.
        val passwords = Secrets.passwords(this).mapNotNull { runCatching { Secrets.open(it, k) }.getOrNull() }
        val passkeys = Secrets.passkeys(this).mapNotNull { runCatching { Secrets.open(it, k) }.getOrNull() }
        if (passwords.isEmpty() && passkeys.isEmpty()) return@askPassword failed(R.string.pk_failed)
        val lost = Secrets.passwords(this).size + Secrets.passkeys(this).size - passwords.size - passkeys.size
        inBackground({ SecretsFile.write(SecretsFile.Contents(passwords, passkeys), password) }) { result ->
            password.fill(' ')
            val bytes = result.getOrNull() ?: return@inBackground failed(R.string.pk_failed)
            toWrite = bytes to counted(R.string.pk_exported, passwords.size + passkeys.size, lost)
            toList()
            create("${ShellConfig.load(this).name}.wrappli-passwords")
        }
    }

    /** "Exported: 5", and what could not be read, if any. */
    private fun counted(text: Int, n: Int, lost: Int) = getString(text, n) + (if (lost > 0) "\n" + getString(R.string.pk_skipped, lost) else "")

    @Deprecated("Activity result API is AndroidX; the shell has no AndroidX activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_EXPORT && requestCode != REQUEST_IMPORT) return
        picking = false
        main.removeCallbacks(tooLong)
        Secrets.tripOver()
        val uri: Uri? = data?.data?.takeIf { resultCode == RESULT_OK }
        if (requestCode == REQUEST_EXPORT) {
            val what = toWrite
            toWrite = null
            if (uri == null) return
            // Android ended the app meanwhile: nothing to write, and the file (perhaps an older copy) stays as it is.
            if (what == null) return say(this, getString(R.string.pk_failed))
            // Written even if the screen is closed meanwhile.
            val app = applicationContext
            inBackground({ app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(what.first) } }) { say(this, if (it.isSuccess) what.second else getString(R.string.pk_failed)) }
        } else if (uri != null) inBackground({ contentResolver.openInputStream(uri)!!.use { LinkDomains.readAtMost(it, SecretsFile.MAX_SIZE + 1) } }) { read ->
            val bytes = read.getOrNull() ?: return@inBackground say(this, getString(R.string.pk_failed))
            if (!SecretsFile.isOurs(bytes)) return@inBackground say(this, getString(R.string.pk_bad_file))
            if (opened) open { importPage(bytes) } else toImport = bytes
        }
    }

    private fun importPage(bytes: ByteArray) = askPassword(R.string.pk_import_title, R.string.pk_import_help, twice = false) { password, failed ->
        inBackground({ SecretsFile.read(bytes, password) }) { result ->
            password.fill(' ')
            val all = result.getOrElse { return@inBackground failed(if (it is SecretsFile.WrongPassword) R.string.pk_wrong_password else R.string.pk_bad_file) }
            val k = key
            // The app keeps nothing yet: its key is made now, with an unlock.
            if (k != null) take(all, k) else unlock({ failed(null) }) { take(all, it) }
        }
    }

    private fun take(all: SecretsFile.Contents, k: ByteArray) {
        // What the app has stays: the file may be older.
        val passkeys = Secrets.passkeys(this)
        val newKeys = all.passkeys.distinctBy { it.id }.filter { e -> passkeys.none { it.id == e.id } }.map { Secrets.close(it, k) }
        val passwords = Secrets.passwords(this)
        val newPasswords = all.passwords.distinctBy { it.origin to it.user }.filter { e -> passwords.none { it.origin == e.origin && it.user == e.user } }.map { Secrets.close(it, k) }
        val ok = Secrets.savePasskeys(this, passkeys + newKeys) && Secrets.savePasswords(this, passwords + newPasswords)
        say(this, if (ok) counted(R.string.pk_imported, newKeys.size + newPasswords.size, all.skipped) else getString(R.string.pk_failed))
        toList()
    }

    /** A page asking for a file's password. [then] gets it, and says through its second argument what went wrong (null: nothing to say). */
    private fun askPassword(name: Int, help: Int, twice: Boolean, then: (CharArray, (Int?) -> Unit) -> Unit) {
        title.setText(name)
        text(getString(help))
        val first = field(R.string.pk_password, secret = true)
        val again = if (twice) field(R.string.pk_password_again, secret = true) else null
        lateinit var go: Button
        go = button(R.string.pk_continue) {
            when {
                twice && first.length() < 8 -> first.error = getString(R.string.pk_password_short)
                again != null && again.text.toString() != first.text.toString() -> again.error = getString(R.string.pk_passwords_differ)
                first.length() == 0 -> Unit
                else -> {
                    go.isEnabled = false
                    then(CharArray(first.length()).also { TextUtils.getChars(first.text, 0, it.size, it, 0) }) { why -> go.isEnabled = true; why?.let { say(this, getString(it)) } }
                }
            }
        }
        first.requestFocus()
    }

    private fun <T> inBackground(work: () -> T, then: (Result<T>) -> Unit) {
        Thread {
            val r = runCatching(work)
            r.exceptionOrNull()?.let { Log.w(Secrets.TAG, "secrets file: ${it.javaClass.simpleName}") }
            main.post { if (!isFinishing && !isDestroyed) then(r) }
        }.start()
    }

    // ---- Pieces: the look of Wrappli's settings ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun themed(attr: Int) = obtainStyledAttributes(intArrayOf(attr)).let { t -> try { t.getDrawable(0) } finally { t.recycle() } }
    private fun wide(top: Int = 0) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(16), dp(top), dp(16), 0) }

    private fun label(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun text(s: String) = box.addView(label(s, 14f, colors.dim), wide(8))
    private fun head(text: Int) = box.addView(label(getString(text), 14f, colors.accent).apply { typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }, wide(20))
    private fun line() = box.addView(View(this).apply { setBackgroundColor(colors.dim and 0x00ffffff or 0x33000000) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(1).coerceAtLeast(1)).apply { setMargins(dp(16), dp(12), dp(16), dp(4)) })

    private fun row(first: String, second: String = "", next: Boolean = false, tap: () -> Unit) = box.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(52)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = themed(android.R.attr.selectableItemBackground)
        isFocusable = true
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(first, 16f, colors.text))
            if (second.isNotEmpty()) addView(label(second, 12f, colors.dim))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (next) addView(ImageView(context).apply { setImageResource(R.drawable.ic_next); imageTintList = ColorStateList.valueOf(colors.dim) }, LinearLayout.LayoutParams(dp(24), dp(24)))
        setOnClickListener { tap() }
    }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    private fun value(name: Int, value: String, mono: Boolean = false) {
        box.addView(label(getString(name), 12f, colors.dim), wide(12))
        box.addView(label(value, 18f, colors.text).apply {
            // Left to right inside, and still at the side of its name.
            textDirection = View.TEXT_DIRECTION_LTR
            if (mono) typeface = android.graphics.Typeface.MONOSPACE
        }, wide(2))
    }

    private fun field(hint: Int, secret: Boolean) = EditText(this).apply {
        setHint(hint)
        inputType = InputType.TYPE_CLASS_TEXT or (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        box.addView(this, wide(12))
    }

    private fun button(text: Int, tap: () -> Unit) = Button(this).apply {
        setText(text)
        setOnClickListener { tap() }
        box.addView(this, wide(20))
    }

    private fun confirm(title: Int, text: String, yes: Int, then: () -> Unit) = confirm(getString(title), text, yes, then)
    private fun confirm(title: String, text: String, yes: Int, then: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text).setPositiveButton(yes) { _, _ -> then() }.setNegativeButton(R.string.cancel, null).show()
            .window?.run { addFlags(WindowManager.LayoutParams.FLAG_SECURE); decorView.filterTouchesWhenObscured = true }
    }
}
