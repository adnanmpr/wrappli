package net.wzmn.wrappli.manager

import android.app.Activity
import android.app.Fragment
import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import androidx.annotation.Keep

/** Android 9: its fingerprint question does not take the screen lock instead, so the phone's own "confirm your screen lock" screen asks. */
@Keep
@Suppress("DEPRECATION")
class ScreenLockQuestion : Fragment() {
    private var confirmed: (() -> Unit)? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val i = if (confirmed == null) null else activity.getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(arguments.getString("title"), arguments.getString("text"))
        // Made again by Android with its screen: nobody waits for this one any more.
        if (i == null || runCatching { startActivityForResult(i, 1) }.isFailure) leave()
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        if (result == Activity.RESULT_OK) confirmed?.invoke()
        leave()
    }

    private fun leave() { fragmentManager?.beginTransaction()?.remove(this)?.commitAllowingStateLoss() }

    companion object {
        fun ask(a: Activity, title: String, text: String, onConfirmed: () -> Unit) {
            val q = ScreenLockQuestion().apply {
                confirmed = onConfirmed
                arguments = Bundle().apply { putString("title", title); putString("text", text) }
            }
            runCatching { a.fragmentManager.beginTransaction().add(q, "screen-lock").commitAllowingStateLoss() }
        }
    }
}
