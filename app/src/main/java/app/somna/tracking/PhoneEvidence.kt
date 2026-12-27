package app.somna.tracking

import app.somna.data.MINUTE
import app.somna.data.Range

/**
 * Reduce a chronological stream during a single query. Only the preceding
 * foreground package is needed. Neither a lit screen nor media input establishes
 * wakefulness. These conservative thresholds are review hints, not a diagnosis.
 */
internal class PhoneEvidence(
    private val clocks: Set<String>,
    private val launchers: Set<String>,
    private val homeScreens: Set<Pair<String, String>> = emptySet(),
) {
    private var interactive = false
    private var locked: Boolean? = null
    private var previous: String? = null
    private var first = 0L
    private var last = 0L
    private var visits = 0
    private val result = mutableListOf<Range>()
    val ranges: List<Range> get() = result

    private fun clear() {
        previous = null
        visits = 0
    }

    fun restart() {
        screen(false)
        locked = null
    }

    fun screen(on: Boolean) {
        clear()
        interactive = on
        if (!on && locked == false) locked = null
    }

    fun keyguard(shown: Boolean) {
        clear()
        locked = shown
    }

    fun foreground(time: Long, name: String?, activity: String? = null) {
        if (!interactive || locked == true) return
        if (name.isNullOrBlank() || name in clocks) {
            clear()
            return
        }
        if (name == previous || name in launchers || name in systemUi) return
        if (activity != null && (name to activity) in homeScreens) return
        // Rapid redirects and long gaps both break continuity. Within one app
        // onResume can fire repeatedly without anyone using the phone.
        if (time - last !in 5_000L..2 * MINUTE) clear()
        if (visits == 0) first = time
        previous = name
        last = time
        visits++

        val confirmed = if (locked == false) visits >= 3 && last - first >= MINUTE
            else visits >= 4 && last - first >= 90_000L
        if (!confirmed) return
        val range = Range(first, last)
        if (result.lastOrNull()?.start == first) result[result.lastIndex] = range
        else result.add(range)
    }
}

private val systemUi = setOf(
    "android", "com.android.systemui", "com.android.permissioncontroller",
    "com.google.android.permissioncontroller",
)
