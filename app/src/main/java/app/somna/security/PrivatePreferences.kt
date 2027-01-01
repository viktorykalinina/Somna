package app.somna.security

import android.content.Context
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val stores = mutableMapOf<String, PrivatePreferences>()
private val names = setOf("somna.drive", "somna.sharing", "somna.document", "somna.progressfile",
    "somna.comparison", "screen_tracking", "watch", "somna.appearance", "somna.sounds", "somna.reminders")

internal fun preparePreferences(context: Context) {
    names.forEach { privatePreferences(context, it) }
}

internal fun privatePreferences(context: Context, name: String): PrivatePreferences = synchronized(stores) {
    require(name in names)
    stores.getOrPut(name) {
        val old = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        val record = protectedRecord(context, "settings-$name")
        val values = record.open(
            decode = { Json.decodeFromString<Map<String, String>>(it.decodeToString()) },
            legacy = {
                val legacy = old.all
                if (legacy.isEmpty()) null else Json.encodeToString(legacy.mapValues { (_, value) ->
                    check(value is String || value is Boolean || value is Long || value is Int)
                    value.toString()
                }).toByteArray()
            },
            clearLegacy = { if (old.all.isNotEmpty()) check(old.edit().clear().commit()) },
            empty = { emptyMap() }
        )
        PrivatePreferences(values, record)
    }
}

/** Only keys used by Somna. Names, account IDs and values are encrypted together.
 * A durable edit is a complete transaction, including revocations. */
internal class PrivatePreferences(
    initial: Map<String, String>,
    private val record: ProtectedRecord
) {
    @Volatile private var values = initial
    fun getString(key: String, default: String?) = values[key] ?: default
    fun getLong(key: String, default: Long) = values[key]?.toLong() ?: default
    fun getBoolean(key: String, default: Boolean) = values[key]?.toBooleanStrict() ?: default
    fun contains(key: String) = values.containsKey(key)
    fun edit() = Editor()

    inner class Editor {
        private val edits = mutableMapOf<String, String?>()
        private var reset = false
        fun putString(key: String, value: String?) = apply { edits[key] = value }
        fun putLong(key: String, value: Long) = putString(key, value.toString())
        fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
        fun remove(key: String) = putString(key, null)
        fun clear() = apply { reset = true }
        fun commit(): Boolean = synchronized(this@PrivatePreferences) {
            val next = if (reset) mutableMapOf() else values.toMutableMap()
            edits.forEach { (k, v) -> if (v == null) next.remove(k) else next[k] = v }
            if (next == values) return@synchronized true
            try {
                record.write(Json.encodeToString(next).toByteArray())
                values = next
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
