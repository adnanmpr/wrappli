package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import android.widget.Toast
import net.wzmn.wrappli.webmanifest.SecretsFile
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Where the app keeps the passwords ([Passwords]) and passkeys ([Passkeys]) of its sites: its private
 * storage, each one encrypted ([SecretsFile.seal]) with one key of the app's, itself encrypted (the
 * [VAULT]) by a key that never leaves the phone's secure hardware and works once per fingerprint, face
 * or screen lock ([unlock]). They can be exported under a password and restored, and are useless
 * copied off the phone. Readable without unlocking: the sites and the account names, never more.
 */
object Secrets {
    const val TAG = "Wrappli"
    private const val PREFS = "secrets"
    /** The key in the phone's secure hardware that opens the app's own. */
    private const val ALIAS = "secrets"
    /** Another one there, that needs no unlocking: tells whether a typed password is the one kept ([sameMark]). */
    private const val ALIAS_SAME = "secrets-same"
    private const val VAULT = "vault"
    /** How the hardware's key was made: opened once per answer, or (Android 10) for a few seconds after it. */
    private const val ONCE = "once"
    /** The security chip made a key and then could not use it: the ordinary secure hardware instead. */
    private const val NO_CHIP = "noChip"
    /** Letters kept of a [sameMark], 6 bits each. */
    private const val MARK = 2
    const val B64 = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

    class Passkey(val id: String, val rpId: String, val userId: String, val userName: String, val created: Long, val sealed: String)
    class Password(val origin: String, val user: String, val created: Long, val sealed: String, val same: String)

    private val main = Handler(Looper.getMainLooper())
    fun b64(b: ByteArray): String = Base64.encodeToString(b, B64)
    fun say(a: Activity, text: String) = Toast.makeText(a, text, Toast.LENGTH_LONG).show()

    /** Without a screen lock on the phone there is nothing to guard them with. */
    fun available(c: Context) = c.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    // ---- Unlocking ----

    /** The question on the screen now: only the latest counts, an earlier one is dropped with its answer. */
    private class Question(val cancel: CancellationSignal, val failed: (Boolean) -> Unit) { var over = false }
    private var question: Question? = null
    /** A question is open: one the user did not ask for must not take its place. */
    val isAsking get() = question?.over == false
    private val endTrip = Runnable { AppLock.expectReturn(false) }

    /** The app is about to be covered by a screen it started itself (the PIN, a file picker): not a way out of it. */
    fun expectTrip() { main.removeCallbacks(endTrip); AppLock.expectReturn() }
    fun tripOver() { main.removeCallbacks(endTrip); main.postDelayed(endTrip, 1000) }

    /**
     * Android's own fingerprint / face / screen lock question, then [then] with the key that opens what is
     * kept (wiped after it). [confirm]: a face alone is not enough, the user also taps. [failed]: not answered, or [then] could not end; true when it was the user's own no.
     */
    fun unlock(a: Activity, title: String, text: String?, cancel: CancellationSignal, failed: (Boolean) -> Unit, confirm: Boolean = false, then: (ByteArray) -> Unit) {
        question?.let { old -> if (!old.over) { old.over = true; runCatching { old.cancel.cancel() }; old.failed(true) } }
        val q = Question(cancel, failed)
        question = q
        fun end(byUser: Boolean, why: String) {
            if (q.over) return
            q.over = true
            Log.i(TAG, "unlock: $why")
            failed(byUser)
        }
        val stored = prefs(a).getString(VAULT, null)
        val vault = stored?.let { Base64.decode(it, B64) }
        // By how the key was made, not by the phone's version now: it may have been updated since.
        val once = if (vault == null) Build.VERSION.SDK_INT >= 30 else prefs(a).getBoolean(ONCE, false)
        fun cipher(): Cipher {
            fun new() = Cipher.getInstance("AES/GCM/NoPadding")
            if (vault != null) return new().apply { init(Cipher.DECRYPT_MODE, keys().getKey(ALIAS, null) as? SecretKey ?: throw KeyPermanentlyInvalidatedException(), GCMParameterSpec(128, vault, 0, 12)) }
            val chip = a.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) && !prefs(a).getBoolean(NO_CHIP, false)
            if (chip) runCatching { return new().apply { init(Cipher.ENCRYPT_MODE, hardwareKey(once, true)) } }.onFailure { Log.w(TAG, "security chip: $it") }
            return new().apply { init(Cipher.ENCRYPT_MODE, hardwareKey(once, false)) }
        }
        fun use(c: Cipher) {
            check(prefs(a).getString(VAULT, null) == stored) { "opened elsewhere meanwhile" }
            val opened: ByteArray
            if (vault != null) opened = c.doFinal(vault, 12, vault.size - 12)
            else {
                opened = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val closed = try { c.iv + c.doFinal(opened) } catch (e: Exception) { prefs(a).edit().putBoolean(NO_CHIP, true).commit(); throw e }
                check(prefs(a).edit().putString(VAULT, b64(closed)).putBoolean(ONCE, once).commit()) { "could not be saved" }
            }
            try { then(opened) } finally { opened.fill(0) }
        }
        fun lost() {
            // Android drops such keys when the phone's screen lock is turned off: what they closed is gone.
            prefs(a).edit().remove(VAULT).remove(ONCE).remove("passwords").remove("passkeys").commit()
            runCatching { keys().deleteEntry(ALIAS) }
            say(a, a.getString(R.string.pk_gone))
            end(true, "the phone's key is gone")
        }
        val c = try { if (once) cipher() else null } catch (_: KeyPermanentlyInvalidatedException) { return lost() } catch (e: Exception) { return end(false, e.toString()) }
        fun confirmed(c: Cipher?) {
            if (question === q) tripOver()
            if (q.over) return
            try { use(c ?: cipher()); q.over = true } catch (_: KeyPermanentlyInvalidatedException) { lost() } catch (e: Exception) { end(false, e.toString()) }
        }
        if (Android9.here) {
            expectTrip()
            Android9.confirm(a, title, text) { yes ->
                if (yes == true) confirmed(null) else { if (question === q) tripOver(); end(true, "not confirmed") }
            }
            return
        }
        val b = BiometricPrompt.Builder(a).setTitle(title).setConfirmationRequired(confirm)
        if (!text.isNullOrEmpty()) b.setSubtitle(text)
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = confirmed(c)
            override fun onAuthenticationError(code: Int, text: CharSequence) {
                // A question that took this one's place has a trip of its own.
                if (question === q) tripOver()
                end(code in listOf(BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED), "not confirmed ($code)")
            }
        }
        expectTrip()
        try {
            if (c != null) b.build().authenticate(BiometricPrompt.CryptoObject(c), cancel, a.mainExecutor, callback)
            else b.build().authenticate(cancel, a.mainExecutor, callback)
        } catch (e: Exception) { tripOver(); end(false, e.toString()) }
    }

    /**
     * No other app's window over [v], in [w], while a password is offered or shown: nobody taps through one unknowingly.
     * Android 12 and later take such windows away. Refusing covered touches instead (before) made the buttons do nothing,
     * without a word, for whoever has a floating window or a screen dimmer.
     */
    fun noOverlays(w: android.view.Window?, v: android.view.View, on: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) runCatching { w?.setHideOverlayWindows(on) }.onFailure { Log.w(TAG, "overlays: $it") }
        else v.filterTouchesWhenObscured = on
    }

    /** A new one; [chip]: in the phone's security chip, else in its ordinary secure hardware. Only while there is no vault. */
    private fun hardwareKey(once: Boolean, chip: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
            .setUserAuthenticationRequired(true)
            .apply {
                if (once && Build.VERSION.SDK_INT >= 30) setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
                else @Suppress("DEPRECATION") setUserAuthenticationValidityDurationSeconds(10)
                if (chip) setIsStrongBoxBacked(true)
            }.build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    // ---- What is kept ----

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun <T> read(c: Context, name: String, one: (JSONObject) -> T): List<T> {
        val a = JSONArray(prefs(c).getString(name, null) ?: return emptyList())
        return (0 until a.length()).mapNotNull { i -> runCatching { one(a.getJSONObject(i)) }.getOrNull() }
    }

    /** What an entry is closed with: it opens only as this very one, for this very site. */
    private fun bound(vararg of: String) = of.joinToString("\n").toByteArray()

    fun passkeys(c: Context) = read(c, "passkeys") { Passkey(it.getString("id"), it.getString("rpId"), it.getString("userId"), it.optString("userName"), it.optLong("created"), it.getString("key")) }
    fun savePasskeys(c: Context, all: List<Passkey>): Boolean = prefs(c).edit().putString("passkeys", JSONArray(all.map {
        JSONObject().put("id", it.id).put("rpId", it.rpId).put("userId", it.userId).put("userName", it.userName).put("created", it.created).put("key", it.sealed)
    }).toString()).commit()
    fun close(e: SecretsFile.Passkey, opened: ByteArray) = Passkey(e.id, e.rpId, e.userId, e.userName, e.created, b64(SecretsFile.seal(opened, e.key, bound("passkey", e.id, e.rpId, e.userId))))
    fun open(p: Passkey, opened: ByteArray) =
        SecretsFile.Passkey(p.id, p.rpId, p.userId, p.userName, p.created, SecretsFile.open(opened, Base64.decode(p.sealed, B64), bound("passkey", p.id, p.rpId, p.userId)))

    fun passwords(c: Context): List<Password> {
        var long = false
        val all = read(c, "passwords") { o -> Password(o.getString("origin"), o.getString("user"), o.optLong("created"), o.getString("password"), o.optString("same").also { if (it.length > MARK) long = true }.take(MARK)) }
        // Kept whole before 2026-12-24: shortened where they are, too.
        if (long) savePasswords(c, all)
        return all
    }
    fun savePasswords(c: Context, all: List<Password>): Boolean = prefs(c).edit().putString("passwords", JSONArray(all.map {
        JSONObject().put("origin", it.origin).put("user", it.user).put("created", it.created).put("password", it.sealed).put("same", it.same)
    }).toString()).commit()
    fun close(e: SecretsFile.Password, opened: ByteArray) =
        Password(e.origin, e.user, e.created, b64(SecretsFile.seal(opened, e.password.toByteArray(), bound("password", e.origin, e.user))), sameMark(e.origin, e.user, e.password))
    fun open(p: Password, opened: ByteArray) =
        SecretsFile.Password(p.origin, p.user, String(SecretsFile.open(opened, Base64.decode(p.sealed, B64), bound("password", p.origin, p.user))), p.created)

    /** One password for each account of a site: [new] takes the place of the ones it is newer than. */
    fun merged(have: List<Password>, new: List<Password>) = have.filter { h -> new.none { it.origin == h.origin && it.user == h.user } } + new.distinctBy { it.origin to it.user }

    /**
     * A mark of a password, made in the phone's secure hardware: the same password gives the same mark, so one
     * just typed can be told from the kept one without unlocking, and the mark says nothing off this phone. Only 12 bits
     * of it are kept: enough for that (one in 4096 is taken for the same), too few to find a password by trying many.
     */
    fun sameMark(origin: String, user: String, password: String): String = runCatching {
        val key = keys().getKey(ALIAS_SAME, null) as? SecretKey ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
            .apply { init(KeyGenParameterSpec.Builder(ALIAS_SAME, KeyProperties.PURPOSE_SIGN).build()) }.generateKey()
        b64(Mac.getInstance("HmacSHA256").run { init(key); doFinal(bound(origin, user, password)) }).take(MARK)
    }.getOrDefault("")

    /** Sites the user said never to save a password for. */
    fun never(c: Context): Set<String> = prefs(c).getStringSet("never", null).orEmpty().toSet()
    fun setNever(c: Context, all: Set<String>) { prefs(c).edit().putStringSet("never", all).apply() }
}
