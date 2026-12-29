package app.somna.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import java.io.Serializable
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow

internal enum class PinStatus { WAITING, ADDED, UNCONFIRMED }

internal data class WidgetPin(
    val kind: WidgetKind,
    val token: String,
    val previous: Set<Int>,
    val status: PinStatus = PinStatus.WAITING
) : Serializable {
    // The request may be accepted but cancelled, or a launcher may omit its callback.
    // A pre-existing instance or a change in the count alone proves nothing.
    fun checked(bound: IntArray?): WidgetPin = copy(status =
        if (bound?.any { it > 0 && it !in previous } == true) PinStatus.ADDED
        else PinStatus.UNCONFIRMED)
}

internal object WidgetPins {
    const val PINNED = "app.somna.widget.PINNED"
    const val TOKEN = "request"
    val acknowledged = MutableStateFlow<String?>(null)

    fun request(context: Context, host: AppWidgetManager, kind: WidgetKind): WidgetPin? {
        val provider = SleepWidgets.provider(context, kind)
        val pin = WidgetPin(kind, UUID.randomUUID().toString(), host.getAppWidgetIds(provider).toSet())
        // Only the explicit, non-exported provider can receive this one-shot signal.
        // The token belongs to this request. Never trust a supplied widget ID.
        val intent = Intent(PINNED).setComponent(provider).putExtra(TOKEN, pin.token)
        val callback = PendingIntent.getBroadcast(context, kind.ordinal, intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
        if (host.requestPinAppWidget(provider, null, callback)) return pin
        callback.cancel()
        return null
    }
}
