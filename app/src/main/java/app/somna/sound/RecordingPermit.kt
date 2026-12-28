package app.somna.sound

import java.io.File

/** This marker contains no audio or settings. Both durable conditions must hold. */
internal class RecordingPermit(private val marker: File) {
    fun allowed(enabled: Boolean) = enabled && marker.isFile

    fun grant(save: () -> Boolean): Boolean {
        if (marker.exists() && !marker.delete()) return false
        return save() && marker.createNewFile()
    }

    fun revoke(save: () -> Boolean): Boolean {
        val removed = runCatching { !marker.exists() || marker.delete() }.getOrDefault(false)
        val disabled = runCatching { save() }.getOrDefault(false)
        return removed || disabled
    }
}
