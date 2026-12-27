package app.somna.sharing

import java.time.LocalDate

internal const val SELF = "self"

// Store only a reference. Resolve the person's totals against current access every time.
internal fun peerPreferenceKey(ownerId: String?) = if (ownerId == null) "peer-files" else "peer-account-$ownerId"

internal data class Slice(val total: Long, val days: Int) {
    val average get() = if (days == 0) 0L else total / days
    fun value(averageMode: Boolean) = if (averageMode) average else total
}

internal data class ComparisonRow(val id: String, val label: String, val result: Slice)

internal fun compareSleep(
    dates: List<LocalDate>, own: Map<String, Long>, people: List<Person>, peerId: String?, selfLabel: String
): List<ComparisonRow> {
    fun summarize(totals: Map<String, Long>): Slice {
        val values = dates.mapNotNull { totals[it.toString()] }
        return Slice(values.sum(), values.size)
    }
    val mine = ComparisonRow(SELF, selfLabel, summarize(own))
    val peer = people.firstOrNull { it.id == peerId && it.id != SELF && it.id.isNotBlank() }
        ?: return listOf(mine)
    return listOf(mine, ComparisonRow(peer.id, peer.email, summarize(peer.totals)))
}
