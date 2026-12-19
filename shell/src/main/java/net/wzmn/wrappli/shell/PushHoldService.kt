package net.wzmn.wrappli.shell

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * Does nothing itself: while Wrappli is bound to it, a push message is being handled, and Android lets
 * the app use the network also with the battery saver on (manager `PushHold`). Open to others, since
 * the caller is not known here; there is nothing to call.
 */
class PushHoldService : Service() {
    override fun onBind(intent: Intent): IBinder = Binder()
}
