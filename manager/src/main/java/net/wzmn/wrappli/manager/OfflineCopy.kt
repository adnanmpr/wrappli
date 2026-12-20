package net.wzmn.wrappli.manager

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * What an app keeps for offline use (its engine's HTTP cache): size, since when, last brought up to
 * date. Only the app can see it: Wrappli asks with a broadcast, the app calls back through the
 * checked channel ([ShellLinkProvider] "offline", then "offlineInfo"). Deleting works the same way:
 * the app learns it when it asks, never from the broadcast, which anyone could send.
 */
object OfflineCopy {
    private const val ACTION = "net.wzmn.wrappli.shell.action.OFFLINE"

    data class Info(val size: Long, val since: Long, val updated: Long)

    val infos = mutableStateMapOf<String, Info>()
    private val toClear = ConcurrentHashMap.newKeySet<String>()

    fun ask(ctx: Context, pkg: String, clearFirst: Boolean = false) {
        if (clearFirst) toClear += pkg
        ctx.sendBroadcast(Intent(ACTION).setClassName(pkg, SiteReports.READ_SITE_RECEIVER).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
    }

    /** The app asks what to do: delete first or not. */
    fun answer(pkg: String) = Bundle().apply { putBoolean("clear", toClear.remove(pkg)) }

    fun report(pkg: String, b: Bundle) {
        val info = Info(b.getLong("size"), b.getLong("since"), b.getLong("updated"))
        Handler(Looper.getMainLooper()).post { infos[pkg] = info }
    }
}

@Composable
internal fun OfflineCopyDialog(pkg: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var asked by remember { mutableStateOf(0) }
    var confirmDelete by remember { mutableStateOf(false) }
    var noAnswer by remember { mutableStateOf(false) }
    val info = OfflineCopy.infos[pkg]
    LaunchedEffect(asked) {
        noAnswer = false
        if (asked == 0) { OfflineCopy.infos.remove(pkg); OfflineCopy.ask(ctx, pkg) }
        delay(8000)
        if (OfflineCopy.infos[pkg] == null) noAnswer = true
    }
    fun date(t: Long) = DateUtils.formatDateTime(ctx, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.offline_info_delete_q)) },
            text = { Text(stringResource(R.string.offline_info_delete_text)) },
            confirmButton = { TextButton(onClick = {
                confirmDelete = false
                OfflineCopy.infos.remove(pkg)
                OfflineCopy.ask(ctx, pkg, clearFirst = true)
                asked++
            }) { Text(stringResource(R.string.offline_info_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.offline_info_title)) },
        text = {
            Column {
                when {
                    info != null -> {
                        Line(stringResource(R.string.offline_info_size), Formatter.formatShortFileSize(ctx, info.size))
                        // A copy made before the app kept these dates: there is one, its dates are not known.
                        val none = stringResource(if (info.size > 0) R.string.offline_info_unknown else R.string.offline_info_never)
                        Line(stringResource(R.string.offline_info_since), if (info.since > 0) date(info.since) else none)
                        Line(stringResource(R.string.offline_info_updated), if (info.updated > 0) date(info.updated) else none)
                        Text(stringResource(R.string.offline_info_note), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    }
                    noAnswer -> Text(stringResource(R.string.offline_info_no_answer))
                    else -> {
                        Text(stringResource(R.string.offline_info_checking))
                        LinearProgressIndicator(Modifier.padding(top = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = if (info != null && info.size > 0) ({
            TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.offline_info_delete), color = MaterialTheme.colorScheme.error) }
        }) else null,
    )
}

@Composable
private fun Line(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
