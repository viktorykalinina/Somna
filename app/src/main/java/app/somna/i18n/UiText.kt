package app.somna.i18n

import android.content.Context
import androidx.annotation.StringRes

/** Resolve when displayed so background state follows the current activity language. */
class UiText(@param:StringRes val id: Int, vararg args: Any) {
    private val arguments = args.toList()

    fun resolve(context: Context): String {
        if (arguments.isEmpty()) return context.getString(id)
        val resolved = arguments.map { if (it is UiText) it.resolve(context) else it }
        return context.getString(id, *resolved.toTypedArray())
    }

    override fun equals(other: Any?) = other is UiText && other.id == id && arguments == other.arguments
    override fun hashCode() = 31 * id + arguments.hashCode()
}
