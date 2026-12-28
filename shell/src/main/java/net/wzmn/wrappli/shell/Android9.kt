package net.wzmn.wrappli.shell

import android.Manifest
import android.app.Activity
import android.app.Fragment
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.Keep

/**
 * What Android 9 has no newer way for: its fingerprint question does not take the screen lock instead, so the phone's own
 * "confirm your screen lock" screen asks; and a file in Downloads needs the storage permission.
 */
@Suppress("DEPRECATION")
object Android9 {
    val here get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    /** The phone's screen lock (its screen takes a fingerprint too, where there is one). [answer]: null when [a] was closed meanwhile. */
    fun confirm(a: Activity, title: String, text: String?, answer: (Boolean?) -> Unit) {
        val i = a.getSystemService(KeyguardManager::class.java)?.createConfirmDeviceCredentialIntent(title, text)
        if (i == null) answer(false) else show(a, Question().apply { screen = i; this.answer = answer })
    }

    fun mayStore(a: Activity) = !here || a.checkSelfPermission(STORAGE) == PackageManager.PERMISSION_GRANTED

    fun askToStore(a: Activity, answer: (Boolean?) -> Unit) = show(a, Question().apply { this.answer = answer })

    private const val STORAGE = Manifest.permission.WRITE_EXTERNAL_STORAGE

    private fun show(a: Activity, q: Question) {
        runCatching { a.fragmentManager.beginTransaction().add(q, "android9").commitAllowingStateLoss() }.onFailure { q.end(false) }
    }

    /** Waits for the answer, so that no screen of the app has to pass it on. */
    @Keep
    class Question : Fragment() {
        internal var screen: Intent? = null
        internal var answer: ((Boolean?) -> Unit)? = null

        internal fun end(yes: Boolean?) { val then = answer; answer = null; then?.invoke(yes) }

        override fun onCreate(b: Bundle?) {
            super.onCreate(b)
            // Made again by Android with its screen: nobody waits for this one any more.
            if (answer == null) { leave(); return }
            val i = screen
            if (i == null) requestPermissions(arrayOf(STORAGE), 1) else runCatching { startActivityForResult(i, 1) }.onFailure { end(false); leave() }
        }

        override fun onActivityResult(request: Int, result: Int, data: Intent?) { end(result == Activity.RESULT_OK); leave() }

        override fun onRequestPermissionsResult(request: Int, names: Array<out String>, results: IntArray) {
            end(results.firstOrNull() == PackageManager.PERMISSION_GRANTED); leave()
        }

        override fun onDestroy() { super.onDestroy(); end(null) }

        private fun leave() { fragmentManager?.beginTransaction()?.remove(this)?.commitAllowingStateLoss() }
    }
}
